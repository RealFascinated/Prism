# 02 · Freeze independent data and expected results

## Purpose

Freeze independent data and expected results.

## Prerequisites

Merge [01](01-baseline.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/run-benchmarks/SKILL.md`.

## Out of scope

Production algorithms, database access and live load.

## Context

clients/test-vectors/histogram-v1.json already supplies cross-language examples. The stored row has no event UUID. All times are UTC milliseconds and ranges are half open.

## Tasks

1. Create clients/test-vectors/actors.json with named cases, fixed project and kind IDs, UTC build/receipt clocks, input batches and literal expected wire rejections, daily membership, acquisition, intervals, coverage and health transitions. Document units and expected fields in clients/test-vectors/README.md.

2. Create benchmarks/seed/actors.ts as a deterministic producer of sparse web and dense lifecycle fixtures. Include missing properties, reordered receipts, tied timestamps, repeated batches, another project and the same opaque ID in two kinds. Avoid personal data. Keep large data generation separate from the literal oracle.

3. Create benchmarks/runner/actors.test.ts to check vector consistency independently by small-set enumeration, including per-partition and actor-scope ranges, connected versus active offsets, first observed host and closed lengths. Include transport partial errors and overflow as separate counters.

4. Add the topology cases from rules "Sessions and visits" as named vectors with expected network sessions, per-server visits and distinct players: proxy only (switches, rejoin within and beyond grace), backend only (a hop is two sessions, one player), both (proxy authoritative, backend visits per server), proxy added and removed mid-history, and a proxy crash closed at the last event seen.

## Acceptance checks

Two starters with one exact D7 return give 0.5 when mature and null before settlement. [0,10) and [10,20) peak at one. Test 59/60/61 s gaps, 30 min web gaps, resume after idle, missed quit, late earlier host, same-millisecond change and multi-server midnight.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd benchmarks && bun install && bun test runner)
rg -n 'actors.json' benchmarks/runner/actors.test.ts
(cd benchmarks && bun test runner/actors.test.ts)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-02-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-02-build.log"
```

## Hand-off

All suites load the same actors.json by repository path. Keep expected outputs independent of the compiler and builder.
