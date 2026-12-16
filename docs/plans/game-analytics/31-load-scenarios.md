# 31 · Prepare reproducible actor workloads and correctness probes

## Purpose

Prepare reproducible actor workloads and correctness probes.

## Prerequisites

Merge [30](30-fixture-cutover.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/run-benchmarks/SKILL.md`.

## Out of scope

Product tuning, changing thresholds, test-only SQL in production or measuring the final release.

## Context

benchmarks/runner/scenarios.ts declares windowed and ladder tests. benchmarks/seed/sql.ts bulk loads ClickHouse. Existing seed reset must account for derived state. The benchmark project is isolated on 18080.

## Tasks

1. Extend benchmarks/seed/{actors,seed,sql,provisioner,event-loader}.ts for deterministic sparse web, dense heartbeat, multi-server, proxy switch, missing dimension, late replay and unmerged states at 1/7/30/90 days. Use authorized disposable benchmark projects and normal typed producers for correctness checks. Reset raw, derived and pointer state coherently via clean benchmark project provisioning. Leave existing baseline scenario semantics intact.

2. Add benchmarks/k6/scenarios/query-actors.js and register query-actors in benchmarks/runner/scenarios.ts. Reuse benchmarks/k6/lib/{queries,data,query-scenario}.js for typed daily/retention/session/first-touch reads and selective actor requests. Ensure original queries and ingest distributions stay comparable.

3. Add benchmarks/runner/{actor-parity,actor-parity.test}.ts, compare response coverage and intervals with independent vectors, and extend benchmarks/runner/server-stats.ts for lag, bytes rewritten per hot day, memory, merges, read bytes and disk per actor-day. Document bounded workload controls in benchmarks/README.md.

4. Add benchmarks/runner/server-deletion.ts: delete one server of a disposable two-server fixture while the other keeps ingesting, with isolated benchmark credentials. Measure job duration, mutation time, ingest latency of the surviving server during the job and verify unchanged derived actor data.

## Acceptance checks

Check seeded cohort sizes, no old pointers after reset, consumer authorization, no keys in output and parity failures stop measurement. Run only the small harness checks here.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd benchmarks && bun install && bun test runner)
rg -n 'query-actors|actor-parity' benchmarks/runner benchmarks/README.md
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-31-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-31-build.log"
```

## Hand-off

query-actors is a dedicated scenario. actor-parity.ts validates reference results before timing.
