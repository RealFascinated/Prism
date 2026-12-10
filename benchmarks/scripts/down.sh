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

if bench_backend_running; then
	backend_pid="$(cat "$BENCH_PID_FILE")"
	kill "$backend_pid"
	for _ in $(seq 1 60); do
		kill -0 "$backend_pid" 2>/dev/null || break
		sleep 1
	done
	if kill -0 "$backend_pid" 2>/dev/null; then
		echo "backend did not stop in 60s, killing" >&2
		kill -9 "$backend_pid"
	fi
fi
rm -f "$BENCH_PID_FILE"

if [ "$wipe" = true ]; then
	echo "wiping the prism-bench volumes (bench data only)"
	bench_compose down -v
	rm -f "$BENCH_DIR/seed.json"
else
	bench_compose down
fi
