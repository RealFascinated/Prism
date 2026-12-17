#!/usr/bin/env bash
# The standard quick check on the isolated prism-bench stack: starts it, restores the post-seed snapshot (seeding and
# saving it once when none exists), then runs the query suite and the ingest suite in quick mode on the large project.
# Query runs first so they measure the seeded data; the ingest run adds rows afterwards. --all-groups also runs the
# metadata, CRUD, auth and mixed scenarios.
# usage: check.sh [--label <name>] [--all-groups]
# Wrap it in flock "$TMPDIR/bench.lock" when other agents may use the bench stack.
set -euo pipefail
source "$(dirname "${BASH_SOURCE[0]}")/env.sh"

label=""
all_groups=false
while [ $# -gt 0 ]; do
	case "$1" in
		--label)
			label="${2:?--label needs a name}"
			shift
			;;
		--all-groups) all_groups=true ;;
		*) echo "usage: check.sh [--label <name>] [--all-groups]" >&2; exit 2 ;;
	esac
	shift
done

label_arguments=()
if [ -n "$label" ]; then
	label_arguments=(--label "$label")
fi

"$BENCH_SCRIPTS_DIR/up.sh"
"$BENCH_SCRIPTS_DIR/seed.sh" --restore-seed

cd "$BENCH_SCRIPTS_DIR/.."
bun run bench -- query --quick ${label_arguments[@]+"${label_arguments[@]}"}
bun run bench -- ingest --quick ${label_arguments[@]+"${label_arguments[@]}"}
if [ "$all_groups" = true ]; then
	bun run bench -- others --quick ${label_arguments[@]+"${label_arguments[@]}"}
fi
