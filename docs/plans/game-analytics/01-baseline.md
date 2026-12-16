# 01 · Measure the unchanged system before development

## Purpose

Measure the unchanged system before development.

## Prerequisites

Start from the unchanged checkout.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/run-benchmarks/SKILL.md`.

## Out of scope

Product edits, full or huge runs, new SQL and resetting dev data.

## Context

benchmarks/scripts/up.sh builds only when its jar is stopped. The isolated prism-bench backend uses port 18080. The quick suite includes ingest and mixed traffic that change the query population.

## Tasks

1. Read benchmarks/README.md and benchmarks/scripts/env.sh. Install the documented checksum-verified k6 in benchmarks/bin/k6. Record git rev-parse HEAD, dirty status, CPU, memory, Java, Bun, Docker and k6 versions in new $TMPDIR/bench-actors.md. Record the initial dataset sizes and JVM settings.

2. Use benchmarks/scripts/down.sh before up.sh to ensure the correct jar. Check the shared Gradle lock and competing workloads. Schedule each suite alone. Never dump seed.json. Keep raw result directories local.

3. Run three repetitions of the quick suite with identical reset points. Separately reset between ingest and the measured query suite. Record the corresponding result directory names, load and run spread in the findings file. Check benchmarks/runner/{manifest,report,scenarios}.ts for the recorded scenario names.

## Acceptance checks

Verify the manifests identify the unchanged revision and the same large dataset and profile. Preserve failures and reference throughput, error rate and p50/95/99. Exclude noisy runs with a documented cause.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd benchmarks && bun install && bun test runner)
rg -n 'quick|ingest-batch|query-timeseries' benchmarks/runner/scenarios.ts
git rev-parse HEAD
(cd benchmarks && bun install && test -x bin/k6 && scripts/down.sh && scripts/up.sh)
(cd benchmarks && for repeat in 1 2 3; do scripts/seed.sh --reset && bun run bench -- quick --quick --label baseline || exit 1; done)
(cd benchmarks && scripts/seed.sh --reset && bun run bench -- ingest --quick --runs 3 --label baseline && scripts/seed.sh --reset && bun run bench -- query --quick --runs 3 --label baseline && scripts/down.sh)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-01-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-01-build.log"
```

## Hand-off

Keep the before directories under benchmarks/results and their identifiers in $TMPDIR/bench-actors.md for paired comparison.
