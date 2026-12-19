#!/usr/bin/env bash
# Publishes one Minecraft plugin release: versioned jars plus a signed manifest.json that points at them.
#
# The manifest is uploaded last so it never references a jar that is not yet in the bucket. Jars are immutable: the
# script refuses to publish a version whose prefix already exists in the bucket.
#
# Environment:
#   VERSION                   release version, e.g. 0.1.4 (required)
#   JARS_DIR                  directory holding <platform>-<VERSION>-all.jar for paper, velocity and bungeecord
#                             (default: release-jars, relative to the working directory)
#   PLUGINS_SIGNING_KEY       Ed25519 private key as PEM text (required)
#   PLUGINS_S3_BUCKET         bucket that serves the plugin downloads (required unless DRY_RUN=1)
#   PLUGINS_S3_ACCESS_KEY_ID  S3 access key id (required unless DRY_RUN=1)
#   PLUGINS_S3_SECRET_ACCESS_KEY  S3 secret access key (required unless DRY_RUN=1)
#   PLUGINS_S3_ENDPOINT       S3 endpoint URL passed to the AWS CLI as --endpoint-url (required unless DRY_RUN=1)
#   DRY_RUN                   set to 1 to build and sign the manifest without uploading anything
#   PRISM_UPDATE_PUBLIC_KEY   public key the signature is verified against (default: the key shipped in common)
set -euo pipefail

readonly PLUGIN_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
readonly DEFAULT_PUBLIC_KEY="$PLUGIN_ROOT/common/src/main/resources/prism-update-public-key.pem"
readonly PUBLIC_KEY="${PRISM_UPDATE_PUBLIC_KEY:-$DEFAULT_PUBLIC_KEY}"
readonly JARS_DIRECTORY="${JARS_DIR:-release-jars}"
readonly PLATFORMS="paper velocity bungeecord"
readonly DRY_RUN_ENABLED="${DRY_RUN:-0}"
readonly S3_PREFIX="minecraft"
readonly JAR_CACHE_CONTROL="public, max-age=31536000, immutable"
readonly MANIFEST_CACHE_CONTROL="no-cache, max-age=60"

# Logs to stderr so a caller piping stdout gets only the work it asked for.
log() {
	printf '%s\n' "$*" >&2
}

# Fails the job before any upload when a required setting is missing.
require_env() {
	local name="$1"
	if [ -z "${!name:-}" ]; then
		log "$name is required"
		exit 1
	fi
}

# Prints one platform's manifest entry as a JSON object.
# Arguments: path of the jar relative to the manifest URL, sha256 hex digest, byte size.
platform_entry() {
	jq -n --arg file "$1" --arg sha256 "$2" --argjson size "$3" '{file: $file, sha256: $sha256, size: $size}'
}

if [ -z "${VERSION:-}" ] || ! [[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+([.+-][0-9A-Za-z.+-]*)?$ ]]; then
	log "VERSION must be a release version such as 0.1.4"
	exit 1
fi
if [ ! -f "$PUBLIC_KEY" ]; then
	log "public key not found: $PUBLIC_KEY"
	exit 1
fi
require_env PLUGINS_SIGNING_KEY
if [ "$DRY_RUN_ENABLED" != "1" ]; then
	require_env PLUGINS_S3_BUCKET
	require_env PLUGINS_S3_ACCESS_KEY_ID
	require_env PLUGINS_S3_SECRET_ACCESS_KEY
	require_env PLUGINS_S3_ENDPOINT
fi

WORK_DIRECTORY="$(mktemp -d)"
readonly WORK_DIRECTORY
PRIVATE_KEY_FILE="$WORK_DIRECTORY/signing-key.pem"
readonly PRIVATE_KEY_FILE
# The private key lives on disk only while signing; the trap removes the whole work directory on any exit.
trap 'rm -rf "$WORK_DIRECTORY"' EXIT

readonly STAGING_DIRECTORY="$WORK_DIRECTORY/staging"
readonly MANIFEST_FILE="$WORK_DIRECTORY/manifest.json"
readonly SIGNATURE_BINARY="$WORK_DIRECTORY/manifest.sig.bin"
readonly SIGNATURE_FILE="$WORK_DIRECTORY/manifest.json.sig"
mkdir "$STAGING_DIRECTORY"

# Copies each shaded jar into staging under its published name and records its checksum and size.
platform_entries=()
for platform in $PLATFORMS; do
	source_jar="$JARS_DIRECTORY/$platform-$VERSION-all.jar"
	if [ ! -f "$source_jar" ]; then
		log "missing $source_jar"
		exit 1
	fi
	published_name="prism-$platform-$VERSION.jar"
	cp "$source_jar" "$STAGING_DIRECTORY/$published_name"
	sha256="$(sha256sum "$STAGING_DIRECTORY/$published_name" | cut -d' ' -f1)"
	size="$(wc -c <"$STAGING_DIRECTORY/$published_name" | tr -d ' ')"
	# The manifest sits at minecraft/manifest.json, so each file path is relative to that and includes the version folder.
	platform_entries+=("$platform" "$(platform_entry "$VERSION/$published_name" "$sha256" "$size")")
done

released_at="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
platform_json="$(
	args=()
	for ((index = 0; index < ${#platform_entries[@]}; index += 2)); do
		args+=(--argjson "${platform_entries[index]}" "${platform_entries[index + 1]}")
	done
	jq -n "${args[@]}" --arg version "$VERSION" --arg releasedAt "$released_at" \
		'{version: $version, releasedAt: $releasedAt, platforms: {paper: $paper, velocity: $velocity, bungeecord: $bungeecord}}'
)"
printf '%s\n' "$platform_json" >"$MANIFEST_FILE"

# The private key is written with printf (no argv exposure) and deleted as soon as the signature exists.
umask 077
printf '%s\n' "$PLUGINS_SIGNING_KEY" >"$PRIVATE_KEY_FILE"
openssl pkeyutl -sign -rawin -inkey "$PRIVATE_KEY_FILE" -in "$MANIFEST_FILE" -out "$SIGNATURE_BINARY"
rm -f "$PRIVATE_KEY_FILE"

# The published signature is the raw 64-byte Ed25519 signature as one line of base64.
openssl base64 -A -in "$SIGNATURE_BINARY" -out "$SIGNATURE_FILE"
printf '\n' >>"$SIGNATURE_FILE"

# Verify what will be uploaded, decoding the published base64 form, against the public key before anything is sent.
openssl base64 -d -A -in "$SIGNATURE_FILE" -out "$SIGNATURE_BINARY"
openssl pkeyutl -verify -pubin -inkey "$PUBLIC_KEY" -rawin -in "$MANIFEST_FILE" -sigfile "$SIGNATURE_BINARY" >/dev/null
log "manifest signature verified against $PUBLIC_KEY"

if [ "$DRY_RUN_ENABLED" = "1" ]; then
	log "DRY_RUN=1: built $STAGING_DIRECTORY and verified the signature; nothing uploaded"
	cat "$MANIFEST_FILE"
	exit 0
fi

export AWS_ACCESS_KEY_ID="$PLUGINS_S3_ACCESS_KEY_ID"
export AWS_SECRET_ACCESS_KEY="$PLUGINS_S3_SECRET_ACCESS_KEY"
readonly VERSION_PREFIX="$S3_PREFIX/$VERSION/"

# Refuses to touch any version already in the bucket, so a published jar can never change under existing installs.
existing_objects="$(aws s3api list-objects-v2 --bucket "$PLUGINS_S3_BUCKET" --prefix "$VERSION_PREFIX" \
	--max-keys 1 --query KeyCount --output text --endpoint-url "$PLUGINS_S3_ENDPOINT")"
if [ "$existing_objects" != "0" ]; then
	log "$VERSION_PREFIX already exists in the bucket; refusing to overwrite a published version"
	exit 1
fi

for jar in "$STAGING_DIRECTORY"/*.jar; do
	aws s3 cp "$jar" "s3://$PLUGINS_S3_BUCKET/$VERSION_PREFIX$(basename "$jar")" \
		--cache-control "$JAR_CACHE_CONTROL" --content-type application/java-archive \
		--endpoint-url "$PLUGINS_S3_ENDPOINT" --only-show-errors
done

# The manifest and its signature go last so that every file the manifest names is already downloadable.
aws s3 cp "$MANIFEST_FILE" "s3://$PLUGINS_S3_BUCKET/$S3_PREFIX/manifest.json" \
	--cache-control "$MANIFEST_CACHE_CONTROL" --content-type application/json \
	--endpoint-url "$PLUGINS_S3_ENDPOINT" --only-show-errors
aws s3 cp "$SIGNATURE_FILE" "s3://$PLUGINS_S3_BUCKET/$S3_PREFIX/manifest.json.sig" \
	--cache-control "$MANIFEST_CACHE_CONTROL" --content-type text/plain \
	--endpoint-url "$PLUGINS_S3_ENDPOINT" --only-show-errors

log "published minecraft $VERSION to s3://$PLUGINS_S3_BUCKET/$S3_PREFIX/"
