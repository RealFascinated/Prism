#!/usr/bin/env bash
# Publishes one Minecraft plugin release: versioned jars plus a manifest.json that lists them, each with its own signature.
#
# The manifest is uploaded last so it never references a jar that is not yet in the bucket. Jars are immutable: the
# script refuses to publish a version whose prefix already exists in the bucket. Every platform's signature is verified
# against the public key from the manifest as it will be uploaded, before anything is sent.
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
#   DRY_RUN                   set to 1 to build, sign and verify the manifest without uploading anything
#   PRISM_UPDATE_PUBLIC_KEY   public key the signatures are verified against (default: the key shipped in common)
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

# Prints the exact bytes a platform's signature covers: a fixed header, then the platform id, version, jar path,
# sha256 and size, one per line, with no trailing newline. The plugin rebuilds the same string to verify a download.
# Arguments: platform id, version, jar path, sha256 hex digest, byte size.
canonical_string() {
	printf 'prism-plugin-v1\n%s\n%s\n%s\n%s\n%s' "$1" "$2" "$3" "$4" "$5"
}

# Prints one platform's manifest entry as a JSON object.
# Arguments: path of the jar relative to the manifest URL, sha256 hex digest, byte size.
platform_entry() {
	jq -n --arg file "$1" --arg sha256 "$2" --argjson size "$3" '{file: $file, sha256: $sha256, size: $size}'
}

# Verifies one platform's signature as it appears in the manifest file, so the check covers the uploaded bytes and not
# the values held in memory. Exits the script when the signature does not match.
# Arguments: platform id, manifest file.
verify_platform_signature() {
	local platform="$1"
	local manifest="$2"
	local version file sha256 size signature
	version="$(jq -r '.version' "$manifest")"
	IFS=$'\t' read -r file sha256 size signature < <(
		jq -r --arg platform "$platform" '.platforms[$platform] | [.file, .sha256, (.size | tostring), .signature] | @tsv' "$manifest"
	)
	canonical_string "$platform" "$version" "$file" "$sha256" "$size" >"$VERIFY_CANONICAL_FILE"
	printf '%s' "$signature" | openssl base64 -d -A -out "$VERIFY_SIGNATURE_FILE"
	if ! openssl pkeyutl -verify -pubin -inkey "$PUBLIC_KEY" -rawin -in "$VERIFY_CANONICAL_FILE" \
		-sigfile "$VERIFY_SIGNATURE_FILE" >/dev/null 2>&1; then
		log "signature for $platform does not verify against $PUBLIC_KEY"
		exit 1
	fi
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
readonly SIGNATURE_BINARY="$WORK_DIRECTORY/platform.sig.bin"
readonly VERIFY_CANONICAL_FILE="$WORK_DIRECTORY/verify.canonical"
readonly VERIFY_SIGNATURE_FILE="$WORK_DIRECTORY/verify.sig.bin"
mkdir "$STAGING_DIRECTORY"

# Copies each shaded jar into staging under its published name and records its checksum and size.
platform_ids=()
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
	platform_ids+=("$platform")
	platform_entries+=("$(platform_entry "$VERSION/$published_name" "$sha256" "$size")")
done

# The private key is written with printf (no argv exposure) and deleted as soon as every platform is signed.
umask 077
printf '%s\n' "$PLUGINS_SIGNING_KEY" >"$PRIVATE_KEY_FILE"
for ((index = 0; index < ${#platform_ids[@]}; index++)); do
	platform="${platform_ids[index]}"
	entry="${platform_entries[index]}"
	canonical_string "$platform" "$VERSION" "$(jq -r '.file' <<<"$entry")" "$(jq -r '.sha256' <<<"$entry")" \
		"$(jq -r '.size' <<<"$entry")" >"$WORK_DIRECTORY/$platform.canonical"
	openssl pkeyutl -sign -rawin -inkey "$PRIVATE_KEY_FILE" -in "$WORK_DIRECTORY/$platform.canonical" -out "$SIGNATURE_BINARY"
	# The published signature is the raw 64-byte Ed25519 signature as one line of base64.
	signature="$(openssl base64 -A -in "$SIGNATURE_BINARY")"
	platform_entries[index]="$(jq --arg signature "$signature" '. + {signature: $signature}' <<<"$entry")"
done
rm -f "$PRIVATE_KEY_FILE"

released_at="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
platform_json="$(
	args=()
	for ((index = 0; index < ${#platform_ids[@]}; index++)); do
		args+=(--argjson "${platform_ids[index]}" "${platform_entries[index]}")
	done
	jq -n "${args[@]}" --arg version "$VERSION" --arg releasedAt "$released_at" \
		'{version: $version, releasedAt: $releasedAt, platforms: {paper: $paper, velocity: $velocity, bungeecord: $bungeecord}}'
)"
printf '%s\n' "$platform_json" >"$MANIFEST_FILE"

for platform in $PLATFORMS; do
	verify_platform_signature "$platform" "$MANIFEST_FILE"
done
log "verified every platform signature in the manifest against $PUBLIC_KEY"

if [ "$DRY_RUN_ENABLED" = "1" ]; then
	log "DRY_RUN=1: built $STAGING_DIRECTORY and verified the signatures; nothing uploaded"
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

# The manifest goes last so that every jar it names is already downloadable.
aws s3 cp "$MANIFEST_FILE" "s3://$PLUGINS_S3_BUCKET/$S3_PREFIX/manifest.json" \
	--cache-control "$MANIFEST_CACHE_CONTROL" --content-type application/json \
	--endpoint-url "$PLUGINS_S3_ENDPOINT" --only-show-errors

log "published minecraft $VERSION to s3://$PLUGINS_S3_BUCKET/$S3_PREFIX/"
