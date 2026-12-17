#!/usr/bin/env bash
# Stops the benchmark backend and the prism-bench compose project. Data survives unless --wipe is passed.
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/env.sh"

wipe=false
for argument in "$@"; do
	case "$argument" in
		--wipe) wipe=true ;;
		*) echo "usage: down.sh [--wipe]" >&2; exit 2 ;;
	esac
done

bench_stop_backend

if [ "$wipe" = true ]; then
	echo "wiping the prism-bench volumes (bench data only)"
	bench_compose down -v
	rm -f "$BENCH_DIR/seed.json"
else
	bench_compose down
fi
