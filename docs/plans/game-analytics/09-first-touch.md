# 09 · Materialize bounded first activity dimensions separately

## Purpose

Materialize bounded first activity dimensions separately.

## Status

Shipped in 22cbcce: the ClickHouse tables and view (V56–V58, tasks 1–3) and `FirstTouchTests` (task 6).

Moved to [11](11-scheduler-maintenance.md) as its tasks 5 and 6: binding installation, the fence, drain, epoch and ingest gate, and the repair of both first-touch relations. They need the fence, epoch and ingest gate that step 11 builds. Their acceptance cases moved with them.

## Prerequisites

Merge [06c](06c-typed-dashboard-schema.md), [08](08-session-replay.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`.

## Out of scope

Any property promotion, game-specific DDL, dictionaries, second read algorithm, raw-event attribution at query time or Postgres player facts.

## Context

Postgres ActorRules defines activity and ≤4 acquisition dimensions per kind. Insert views cannot call Java rules. Use one small versioned ClickHouse input relation for the view, derived solely from published or staged configuration. Keep acquisition off events columns, actor_day and actor_sessions.

## Tasks

Tasks 1–3 and 6 are shipped (22cbcce). Tasks 4 and 5 moved to step 11.

1. Create R/db/migration/clickhouse/V56__actor_touch_bindings.sql with IF NOT EXISTS for actor_touch_bindings, a MergeTree keyed by (project_id UUID,actor_kind String,revision UInt64,event_name String,dimension String). Store one distinct binding per declared first-activity trigger and dimension, exactly as the project-type pack declares them (Minecraft: join_host, country and platform on its firstActivity event; web: utm_source and country on page_view), no actor IDs. Explicit qualifying names are required for acquisition. Use A/actor/service/ActorRulesValidator.java to enforce this. Generic has no bindings.

2. Add V57__actor_first_touch.sql in that directory. Use AggregatingMergeTree keyed by (project_id,actor_kind,actor_id,dimension,revision) with UUID project, String ID, LowCardinality(String) kind and dimension, UInt64 revision. Store first_state as AggregateFunction(argMin,Tuple(UInt8,String),Tuple(DateTime64(3,'UTC'),DateTime64(3,'UTC'),String)), first_at SimpleAggregateFunction(min,DateTime64(3,'UTC')) and retention_days SimpleAggregateFunction(max,UInt16). Use TTL toDateTime(first_at,'UTC') + toIntervalDay(retention_days), row expiry, no time partition splitting a key. Verify the exact state types in containers.

3. Add V58__actor_first_touch_mv.sql creating actor_first_touch_mv IF NOT EXISTS TO actor_first_touch FROM events joined to distinct bindings on project, kind and event_name. Exclude empty IDs. Extract only the declared flat JSON key by converting native properties to a JSON string inside the insert SELECT and using JSONExtractString with the bound dimension key. Use a SHA-256 digest of deterministically ordered validated fields as payloadDigest, never a raw payload in the state. Emit argMinState(tuple(present,value),tuple(timestamp,received_at,payloadDigest)) including missing as (0,''). All dimensions must select the same first activity. Under this trigger a later host cannot fill an unknown first join. No host on player.join, switches or heartbeats. An absent country stays unknown even when a later entry has one.

4. Moved to [11](11-scheduler-maintenance.md) task 5 (`FirstTouchMaintenance`).

5. Moved to [11](11-scheduler-maintenance.md) task 6 (`ProjectEventMaintenance` for both relations).

6. Create T/analytics/actor/service/FirstTouchTests.java against real ClickHouse. Assert one logical merged value per scoped key using argMinMerge and min(first_at), despite duplicates and out-of-order arrival. Test new dimension by rules alone, independent of the game.

## Open question

The generic pack marks web `page_view` `firstActivity` false (`backend/src/main/resources/projecttypes/generic/pack.json`), yet task 1 binds `utm_source` and `country` to it. Decide whether `page_view` becomes the first-activity event, and how the validator's firstActivity count applies to it, before step 11 installs the web binding (its task 5). Until then no web binding is installed.

## Acceptance checks

FirstTouchTests (task 6) covers one merged value per scoped key and a third dimension from rules alone. The repair cases (first missing then known, late earlier activity, tied receipts, another kind or project, expired winner, retry before and after merge, staged rules, deletion) are checked under step 11.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
for version in 56 57 58; do test "$(find backend/src/main/resources/db/migration/clickhouse -name "V${version}__*.sql" | wc -l)" -eq 1; done
rg -n 'actor_first_touch|actor_touch_bindings' backend/src/main/resources/db/migration/clickhouse
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.actor.service.FirstTouchTests' > "$TMPDIR/gradle-09-test.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-09-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-09-build.log"
```

## Hand-off

actor_first_touch is the sole acquisition source. Group by project, kind, ID, dimension and rules revision. Unknown is distinct from unbuilt coverage. Binding installation and repair writes are owned by FirstTouchMaintenance in step 11.
