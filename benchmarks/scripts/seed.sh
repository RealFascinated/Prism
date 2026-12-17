#!/usr/bin/env bash
# Provisions the bench org, projects and API keys through the API, then bulk-loads synthetic events into ClickHouse.
# usage: seed.sh [--small N] [--medium N] [--large N] [--huge] [--reset] [--restore-seed]
#   N accepts k/M suffixes (100k, 10M). Defaults: small 100k, medium 1M, large 10M.
#   --huge loads 100M rows into the large project. --reset deletes the project's existing events first.
#   --restore-seed restores the "seeded" snapshot when it was made with the same sizes, instead of loading again.
#   Without a matching snapshot it seeds from scratch (--reset is implied) and saves the result as "seeded".
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/env.sh"

restore_seed=false
seed_arguments=()
for argument in "$@"; do
	case "$argument" in
		--restore-seed) restore_seed=true ;;
		*) seed_arguments+=("$argument") ;;
	esac
done

# The sizes that identify a seed: everything but the flags that do not change what gets loaded.
snapshot_key_arguments=()
for argument in ${seed_arguments[@]+"${seed_arguments[@]}"}; do
	[ "$argument" = --reset ] || snapshot_key_arguments+=("$argument")
done
snapshot_key="${snapshot_key_arguments[*]:-}"
seeded_snapshot="$BENCH_SNAPSHOT_DIR/seeded"

mkdir -p "$BENCH_DIR"
if [ "$restore_seed" = true ] && [ -f "$seeded_snapshot/seed-arguments" ] && [ "$(cat "$seeded_snapshot/seed-arguments")" = "$snapshot_key" ]; then
	echo "restoring the seeded snapshot (seed arguments: ${snapshot_key:-defaults}) instead of loading again"
	exec "$BENCH_SCRIPTS_DIR/snapshot.sh" restore seeded
fi

cd "$BENCH_SCRIPTS_DIR/.." && bun install --silent
if [ "$restore_seed" = true ]; then
	seed_arguments+=(--reset)
fi
bun seed/seed.ts ${seed_arguments[@]+"${seed_arguments[@]}"}

if [ "$restore_seed" = true ]; then
	"$BENCH_SCRIPTS_DIR/snapshot.sh" save seeded
	printf '%s\n' "$snapshot_key" > "$seeded_snapshot/seed-arguments"
fi
