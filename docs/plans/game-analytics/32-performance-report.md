# 32 · Measure the finished build and report pass or stop

## Purpose

Measure the finished build and report pass or stop.

## Prerequisites

Merge [31](31-load-scenarios.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/run-benchmarks/SKILL.md`.

## Out of scope

Any implementation changes, projection trials, tuning, unrequested full or huge runs and modifications to thresholds or data to pass.

## Context

Use $TMPDIR/bench-actors.md for initial SHA, machine, dataset and before result IDs. benchmarks/scripts/up.sh reuses a running jar, so stop the isolated jar before rebuilding. Query pressure depends on prior ingest.

## Tasks

1. Read benchmarks/README.md and verify machine, JVM, k6 checksum, workload, SHA and absence of competing builds. Run load only on prism-bench (docker/compose.bench.yml, 18080). Complete dev verification before starting timed work. Never print seed.json.

2. Reproduce three quick runs at matching reset points, plus isolated ingest and query runs separated by seed.sh --reset. Run the new query-actors workload at 1/7/30/90 days after parity. Compare only matched original rows and separately report new workloads. Assign BEFORE and AFTER to corresponding result directory names for each pair.

3. Record p50/95/99, throughput, errors, memory, disk per actor-day, read bytes, EXPLAIN indexes=1 for the chosen queries, merge debt, expiry work, replay lag and hot-day rewrite volume. Add timings, spread and a before/after chart to $TMPDIR/bench-actors.md via benchmarks/runner/compare.ts results. Include server-deletion.ts output on a fresh isolated two-server project, verify all checks and report job duration and surviving-server ingest latency during the job. Report the server deletion mutation separately: wall time, bytes read and rewritten, parts rewritten, with and without V59 MATERIALIZE COLUMN finished, against the 01 dataset.

   Gates this step measures and reports, without changing the design:
   - **Row-copy budget**: rows written per dirty actor per publish cycle, and rows written for one late event, against the changed-session count (08 SessionDiff). Report the ratio per cycle.
   - **Tombstone gate**: ingest p99 with the one-lookup-per-batch deleted-server check (28 task 3). If it misses the owner's ingest budget, report it; caching is then the owner's call, not a tuning change here.
   - **Probe budget**: p95 latency of a cohort-family request at the 2,700-probe cap (12), and at half of it.
   - **Backfill**: duration and rows per second for each actor_day backfill unit (05) on the scale check.
   - **Session builder**: the 07b parity and timing numbers are reproduced on the final build for the chosen builder.


4. Apply the existing saturation criterion p99 <500 ms, errors <0.1%, achieved rate ≥95% of target. Report regressions beyond run spread and compare owner-agreed storage/replay budgets. Stop and report misses or failed parity to the owner. Make no changes to the design.

## Acceptance checks

Keep complete manifests, results and findings with pass/fail per measure. New scenarios have no invented baseline. Stop on a miss and leave the next decision to the owner.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd benchmarks && bun install && bun test runner)
rg -n 'query-actors|quick' benchmarks/runner/scenarios.ts
(cd benchmarks && scripts/down.sh && scripts/up.sh)
(cd benchmarks && for repeat in 1 2 3; do scripts/seed.sh --reset && bun run bench -- quick --quick --label actors || exit 1; done)
(cd benchmarks && scripts/seed.sh --reset && bun run bench -- ingest --quick --runs 3 --label actors && scripts/seed.sh --reset && bun run bench -- query --quick --runs 3 --label actors)
(cd benchmarks && scripts/seed.sh --reset && bun runner/actor-parity.ts && bun run bench -- query-actors --quick --runs 3 --label actors)
(cd benchmarks && bun runner/server-deletion.ts)
(cd benchmarks && bun run compare -- "results/$BEFORE" "results/$AFTER" && scripts/down.sh)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-32-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-32-build.log"
```

## Hand-off

The release gate consumes the signed-off measurements and identified misses. Only findings are produced here.
