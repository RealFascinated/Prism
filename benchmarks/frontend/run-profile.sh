#!/usr/bin/env bash
# Runs the whole measurement set for one profile (desktop | mobile | slow), sequentially. Needs stack.sh and the
# variants (variant.sh map, variant.sh unmin) up. Results go to $BENCH_OUT (default /mnt/data/liam/claude/temp/frontend-bench).
# Usage: run-profile.sh <profile> [runs]
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
profile="${1:?profile}"
runs="${2:-3}"
log="${BENCH_OUT:-/mnt/data/liam/claude/temp/frontend-bench}/logs"
mkdir -p "$log"
step() {
	local name="$1"
	shift
	echo "[$(date +%T)] $name"
	"$@" > "$log/$profile-$name.log" 2>&1 || echo "  FAILED $name (see $log/$profile-$name.log)"
}
step load node run-load.mjs --profile "$profile" --runs "$runs" --pages login,dashboard,projects,overview,metrics,metricDetail,projectSettings
step interact node run-interact.mjs --profile "$profile" --runs "$runs"
step trace-load node run-deep.mjs --profile "$profile" --kind trace --pages login,dashboard
step coverage node run-deep.mjs --profile "$profile" --kind coverage --pages login,dashboard
BENCH_BASE_URL=https://127.0.0.1:4444 step cpu node run-deep.mjs --profile "$profile" --kind cpu --pages dashboard
step trace-interact node run-interact.mjs --profile "$profile" --runs 1 --trace --steps idle,scroll,hover,resize,range --tag=-traced
echo "[$(date +%T)] done $profile"
