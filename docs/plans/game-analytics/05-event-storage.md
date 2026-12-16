# 05 · Add typed event storage and retry-safe daily facts

## Purpose

Add typed event storage and retry-safe daily facts. The migrator only runs DDL; history is filled by a bounded, resumable background job.

## Prerequisites

Merge [02](02-reference-vectors.md) and [04](04-actor-kinds.md) first. Step 04 provides the published rules that the activity-names writer hooks into.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`.

## Out of scope

Session rows, counters, a projection, changes to events_hourly and new ingest semantics.

## Context

R/db/migration/clickhouse/V1__events.sql sorts by project, date, event, actor hash and timestamp. V34 adds the receipt index. Insert views see new blocks only. The in-house migrator runs one statement per file under a lock that is treated as stale after 5 minutes (ClickHouseMigrator.java:52). A migration therefore never scans history. No producer should send a new identity until typed reads are ready.

```bash
set -e
for version in 50 51 52 53 54; do test -z "$(find backend/src/main/resources/db/migration/clickhouse -name "V${version}__*.sql" -print)"; done
```

## Tasks

1. Add R/db/migration/clickhouse/V50__event_actor_kind.sql. ALTER TABLE events ADD COLUMN IF NOT EXISTS actor_kind LowCardinality(String) DEFAULT 'generic' AFTER actor_id. Keep the existing sort key and received_at index. Historical empty IDs stay unattributed.

2. Add V51__actor_activity_names.sql: CREATE TABLE IF NOT EXISTS actor_activity_names, ReplacingMergeTree(revision) keyed by (project_id UUID, actor_kind LowCardinality(String), event_name LowCardinality(String)), with revision UInt64 and a 0/1 active flag. It holds one row per qualifying activity name that a kind's published rules declare. A/actor/service/ActorActivityNames.java writes it on every rule publish from step 04, so the view below never names events that no rule qualifies.

3. Create V52__actor_day.sql: CREATE TABLE IF NOT EXISTS actor_day using AggregatingMergeTree, monthly day partitions and ORDER BY (project_id UUID, actor_kind LowCardinality(String), day Date, event_name LowCardinality(String), actor_id String). Use first_at and last_at SimpleAggregateFunction min/max DateTime64(3,'UTC'), retention_days SimpleAggregateFunction(max,UInt16), UTC day-start TTL plus retention_days, non_replicated_deduplication_window=1000000 and ttl_only_drop_parts=0.

4. Add V53__actor_day_mv.sql creating actor_day_mv IF NOT EXISTS TO actor_day. It groups nonempty IDs by the full key using toDate(timestamp,'UTC'), min and max timestamp and max retention, and keeps only rows whose (project_id, actor_kind, event_name) is active in actor_activity_names. Heartbeat-only names are included only where a rule declares them as activity. Never use POPULATE or sum repeated rows.

5. Add V54__actor_day_backfill_progress.sql: ReplacingMergeTree(updated_at) keyed by (project_id, actor_kind, month UInt32), with state Enum8 (pending, complete) and updated_at. ActorDayBackfillTasks is a recurring db-scheduler task that this step registers (the starter is already in `backend/build.gradle.kts`). It runs every 30 seconds as a single-execution job and does one unit per run, per (project, kind, retained month): INSERT INTO actor_day SELECT with the identical grouping, the same active-names filter as V53 and the day starts still retained, restricted to that month, then records complete. Each unit is one statement of bounded size, is retried on failure and is idempotent because min/max extrema regroup to the same values. Migrations never run it, so no migrator lock is held for the backfill. Step 11 does not change this task.

6. actor_day reads are gated by the progress table. A project's kind reports building until every retained month is complete, never a partial count of zero (step 12 consumes this).

7. Add actor_day to A/clickhouse/ProjectEventMaintenance.java delete, count and retention updates. Extend T/analytics/clickhouse/ClickHouseMigratorTests.java and T/support/EventFixtures.java to cover historical rows, replay and current inserts. Test migration in isolated containers with writes stopped and async buffers drained.

## Acceptance checks

Named tests, run in isolated ClickHouse containers:
- `cc.fascinated.prism.analytics.clickhouse.ClickHouseMigratorTests`: each of V50–V54 applies once, V53 writes only active names, and a second run changes nothing.
- `cc.fascinated.prism.analytics.actor.service.ActorDayBackfillTests`: compares grouped retained raw keys and extrema before and after repeated units and merges; covers empty IDs, expiry before TTL merge, project deletion, lowered retention without touching another project, and a unit that fails halfway then retries.

Scale check (run once, not a unit test): a synthetic 1e9-row events table in an isolated container. Each backfill unit must finish in under 5 minutes, the migrator lock is never taken for it, and the per-unit duration and rows-per-second are recorded for the step 32 report.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
for version in 50 51 52 53 54; do test "$(find backend/src/main/resources/db/migration/clickhouse -name "V${version}__*.sql" | wc -l)" -eq 1; done
rg -n 'actor_day|actor_kind|actor_activity_names' backend/src/main/resources/db/migration/clickhouse
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.clickhouse.ClickHouseMigratorTests' --tests 'cc.fascinated.prism.analytics.actor.service.ActorDayBackfillTests' > "$TMPDIR/gradle-05-test.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-05-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-05-build.log"
```

## Hand-off

Read actor_day by grouped keys and extrema on complete UTC days, only after its backfill progress is complete. Raw events remain authoritative for partial days, properties and multiplicity.
