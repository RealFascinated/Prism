# 07b · Spike native ClickHouse sessionisation against the Java replay

## Purpose

Measure a ClickHouse-native per-day session builder against the JVM replay before either is built. The owner rules from these numbers which builder ships. Only one builder ships.

## Prerequisites

Merge [02](02-reference-vectors.md) and [05](05-event-storage.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md, `.claude/skills/run-benchmarks/SKILL.md` and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

Merged product code for either builder, a dual path in the product, a new public endpoint, changing the session contract in [08](08-session-replay.md), and tuning either side to win.

## Context

The session contract (08) is the oracle. The Java replay (SessionReplay, ordered by timestamp, terminal, join, evidence, receipt and payload) is the reference. Heartbeats (30 s per player) dominate event volume, so the builder's input is mostly heartbeats. The first builder candidate is per-day SQL over events with window functions (`lagInFrame`, running gap detection per actor) that emits the same connected ranges, close reasons and flags. Spike code lives under $TMPDIR and is not merged. Only the numbers and the ruling are recorded.

## Tasks

1. Generate a seeded spike dataset in a disposable ClickHouse database, through the same generator as benchmarks/seed (step 31 is not required). Three tiers: S (1 project, 10k actors, 7 days), M (100k actors, 30 days) and L (the large dataset from the step 01 baseline). Include the difficult cases: 59/60/61 s gaps, exact 30 min gaps, same-millisecond ordering, late bridges, midnight idle, zero-length sessions, missing quits and split pages.

2. Write the native builder as one SQL statement per UTC day that reads events for dirty actors, orders them with the same key as the Java replay, and emits intervals with the same fields as `actor_sessions` (08 task 9). Write the Java side as a throwaway replay in the harness, implementing the 08 tasks 1–6 contract (08 is not built yet). It is not merged, so the parity check in task 3 is the proof that it matches the contract.

3. Parity: both builders must produce identical rows for every vector in clients/test-vectors/actors.json and for all three tiers. Any mismatch stops the spike and goes to the owner.

4. Measure, for each tier, three runs each: wall time per day, p50 and p95 per dirty-actor batch, peak memory (system.query_log memory_usage), bytes read, rows written and CPU time. Measure write amplification: after one late event for one actor, count the rows written by each builder for that day. Chart before/after per tier with the chart-style skill, following the step 32 style (multi-run spread shown).

5. Record the numbers and the chart in the spike report under $TMPDIR/spike-sessions.md. Do not commit it.

## Acceptance checks

- Parity: zero differing rows on all vectors and all tiers, in three runs.
- Each tier has three runs for both builders, with the spread recorded.
- A late-event row count is recorded for both builders.
- The owner's ruling (JVM replay, native SQL, or a stated third option) is recorded in 00-index.md under "Open owner decisions" item 2 and moved to "Decided by owner" when made. Step 08 does not start before it is recorded there; until then 08 (and so 09 and 10) do not start.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
test -s "$TMPDIR/spike-sessions.md"
rg -n 'Parity|late-event|ruling' "$TMPDIR/spike-sessions.md"
```

## Hand-off

If the native builder wins, step 08's replay tasks (1–6) become the SQL builder specified here; the session row, versioning and publication tasks in 08 and 10 stay as written. If the JVM replay wins, the SQL builder is deleted with its harness. The shipped result carries no dual path either way.
