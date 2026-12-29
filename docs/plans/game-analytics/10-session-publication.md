# 10 · Scan receipts and publish session versions

> Superseded on 2026-12-28: sessions are published by the actor engine described in [actor-engine.md](../../actor-engine.md). The text below is the original plan.

## Purpose

Find dirty actors, replay bounded input, write only changed session versions and advance the published revision in one commit.

## Prerequisites

Merge [06c](06c-typed-dashboard-schema.md), [08](08-session-replay.md), [08b](08b-minecraft-session-topology.md), [09](09-first-touch.md) first. The JVM replay (08 task 1) feeds the publisher, per the 07b ruling.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

Per-day generation copies, a sliding seven-day rescan, per-actor checkpoints in Postgres, read-time replay, incremental overwrites of a published day and writes to unrelated tenants.

## Context

A/registry/service/RegistryScanner.java uses received_at_minmax and timestamp day bounds. I/config/IngestProperties.java permits 7d past and 1h future. The scheduler checkpoint is receipt_until on actor_kinds. actor_sessions is versioned by publish_revision (08). actor_kinds owns epoch, revision, pending_rules, receipt_until, built_at, history_from, fenced and published_revision (V11).

## Tasks

1. Create A/actor/service/ActorReceiptScanner.java and A/actor/config/ActorBuildProperties.java. Freeze one UTC T and H = T minus async flush allowance and safety margin. Keyset-page distinct actor IDs with receipts in [previous H−overlap, H), where overlap is at least two flush windows. Bound event days using the ingest skew limits and retained floor. A heartbeat-only receipt marks an actor dirty only when it has an open or pending session; heartbeats that only extend a closed session are skipped.

2. Include newly due event times (previous H, H], open and pending sessions read at the published revision, moving retention edges and a bounded rotating pass over older receipts. Replay all retained input on first run, on revision changes and on expansion. Split oversized receipt horizons without advancing past unfinished work.

3. Create A/actor/service/ReplayInput.java for scoped actor streams with receipts < H and event time ≤ H. Seek behind the earliest change to a proven boundary beyond rejoin reach. Replay all partitions through convergence or the retained end. Order by timestamp, terminal, join, evidence, receipt and canonical payload. Carry ties across pages including identical multiplicity. Keep temporary work bounded and delete it on failure. This feeds the 08 replay builder.

4. Create T/analytics/actor/service/ActorReceiptScannerTests.java with real inserts and a fixed clock.

5. Create A/actor/service/SessionPublisher.java. ActorBuildService (step 11) calls it once per dirty kind inside that kind's single-execution job; it has no schedule of its own. Before each write it verifies project existence, deletion, fence and epoch. For every dirty actor it runs the builder, then SessionDiff (08 task 8), and writes only new or changed versions and tombstones at publish_revision = published_revision + 1. It collects the old and new UTC start days of those rows, including days that lose their last start.

6. Verify each staged write with durable ClickHouse writes: counts, coverage and max_end must match the builder output for the dirty set. Rows at the new revision are invisible until step 7 commits. An empty replacement writes tombstones only. Mode none keeps progressing without intervals.

7. Extend A/actor/service/ActorSnapshotService.java and A/actor/repository/ActorKindRepository.java. In one @Modifying transaction, CAS project, epoch, revision and previous H; advance published_revision to the new value; activate reconciled rules and touch revision; set H, T and the history floor. Roll back on conflict. A rolled-back revision leaves invisible rows that VersionCleanup (task 8) removes.

8. Create A/actor/service/VersionCleanup.java. It deletes rows above the published revision (failed publications) and superseded rows older than the maximum reader deadline, in bounded batches under builder exclusion, rechecking published_revision before each batch. A superseded row is removed only after every reader that could pin it has finished, so the deadline is the longest reader lifetime. Add T/analytics/actor/service/SessionPublisherTests.java and VersionCleanupTests.java.

## Acceptance checks

Named tests (`ActorReceiptScannerTests`, `SessionPublisherTests`, `VersionCleanupTests`) cover:
- outage longer than 7 days, late async visibility, equal timestamps at the page edge, due future events, unchanged open sessions, another tenant and a moving history floor;
- write amplification: after one late event for one actor, SessionPublisherTests asserts the rows written equal the changed sessions plus tombstones, never the rows of other actors on that day;
- crashes after staged writes and before commit (the rows stay invisible and VersionCleanup removes them), stale revisions, simultaneous readers pinned to an older revision seeing no mixed revision, CAS loss, deleted project and multi-day correction;
- the row-copy budget per cycle, measured in step 32.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
rg -n 'ActorReceiptScanner|ReplayInput|SessionPublisher|VersionCleanup' backend/src/main/java
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.actor.service.ActorReceiptScannerTests' --tests 'cc.fascinated.prism.analytics.actor.service.SessionPublisherTests' --tests 'cc.fascinated.prism.analytics.actor.service.VersionCleanupTests' > "$TMPDIR/gradle-10-test.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-10-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-10-build.log"
```

## Hand-off

ActorReceiptScanner supplies bounded dirty sets and H. ReplayInput supplies ordered streams to the builder. SessionPublisher publishes only complete horizons by advancing published_revision. Readers pin that one value.
