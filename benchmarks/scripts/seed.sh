#!/usr/bin/env bash
# Provisions the bench org, projects and API keys through the API, then bulk-loads synthetic events into ClickHouse.
# usage: seed.sh [--small N] [--medium N] [--large N] [--huge] [--reset]
#   N accepts k/M suffixes (100k, 10M). Defaults: small 100k, medium 1M, large 10M.
#   --huge loads 100M rows into the large project. --reset deletes the project's existing events first.
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/env.sh"

mkdir -p "$BENCH_DIR"
cd "$BENCH_SCRIPTS_DIR/.." && bun install --silent
exec bun seed/seed.ts "$@"
