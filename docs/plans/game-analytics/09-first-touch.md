# 09 · Materialize bounded first activity dimensions separately

## Purpose

Materialize bounded first activity dimensions separately.

## Prerequisites

Merge [06c](06c-typed-dashboard-schema.md), [08](08-session-replay.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`.

## Out of scope

Any property promotion, game-specific DDL, dictionaries, second read algorithm, raw-event attribution at query time or Postgres player facts.

## Context

Postgres ActorRules defines activity and ≤4 acquisition dimensions per kind. Insert views cannot call Java rules. Use one small versioned ClickHouse input relation for the view, derived solely from published or staged configuration. Keep acquisition off events columns, actor_day and actor_sessions.

```bash
set -e
for version in 56 57 58; do test -z "$(find backend/src/main/resources/db/migration/clickhouse -name "V${version}__*.sql" -print)"; done
```

## Tasks

1. Create R/db/migration/clickhouse/V56__actor_touch_bindings.sql with IF NOT EXISTS for actor_touch_bindings, a MergeTree keyed by (project_id UUID,actor_kind String,revision UInt64,event_name String,dimension String). Store one distinct binding per declared first-activity trigger and dimension, exactly as the project-type pack declares them (Minecraft: join_host, country and platform on its firstActivity event; web: utm_source and country on page_view), no actor IDs. Explicit qualifying names are required for acquisition. Use A/actor/service/ActorRulesValidator.java to enforce this. Generic has no bindings.

2. Add V57__actor_first_touch.sql in that directory. Use AggregatingMergeTree keyed by (project_id,actor_kind,actor_id,dimension,revision) with UUID project, String ID, LowCardinality(String) kind and dimension, UInt64 revision. Store first_state as AggregateFunction(argMin,Tuple(UInt8,String),Tuple(DateTime64(3,'UTC'),DateTime64(3,'UTC'),String)), first_at SimpleAggregateFunction(min,DateTime64(3,'UTC')) and retention_days SimpleAggregateFunction(max,UInt16). Use TTL toDateTime(first_at,'UTC') + toIntervalDay(retention_days), row expiry, no time partition splitting a key. Verify the exact state types in containers.

3. Add V58__actor_first_touch_mv.sql creating actor_first_touch_mv IF NOT EXISTS TO actor_first_touch FROM events joined to distinct bindings on project, kind and event_name. Exclude empty IDs. Extract only the declared flat JSON key by converting native properties to a JSON string inside the insert SELECT and using JSONExtractString with the bound dimension key. Use a SHA-256 digest of deterministically ordered validated fields as payloadDigest, never a raw payload in the state. Emit argMinState(tuple(present,value),tuple(timestamp,received_at,payloadDigest)) including missing as (0,''). All dimensions must select the same first activity. Under this trigger a later host cannot fill an unknown first join. No host on player.join, switches or heartbeats. An absent country stays unknown even when a later entry has one.

4. Create A/actor/service/FirstTouchMaintenance.java. Fence writes and drain async inserts during initial binding installation and activation. Install bindings before backfilling retained events with the identical grouped SELECT per project/kind/revision under the fence. Make repeated inserts merge-safe. For rule changes install the next revision, backfill, reconcile, publish revision by CAS then retire obsolete bindings/states after readers finish. Gate ingest until bootstrap completes.

5. Extend A/clickhouse/ProjectEventMaintenance.java for both relations, including orphan revisions. On advancing history floor remove expired winners and reseed affected keys from retained input under exclusion before marking coverage complete. Reconcile TTL-deleted winners using retained activity membership including missing keys. Shrink first, preserve gaps on extension. Never show an expired first touch during repair. A binding with no entry is different from a missing state for an observed entry. Publish coverage with the same epoch as session progress.

6. Create T/analytics/actor/service/FirstTouchTests.java against real ClickHouse. Assert one logical merged value per scoped key using argMinMerge and min(first_at), despite duplicates and out-of-order arrival. Test new dimension by rules alone, independent of the game.

## Acceptance checks

Check first missing then known, late earlier activity, tied receipts, another kind/project, expired winner, retry before and after merge, staged rules and deletion. Load a third dimension without altering any table.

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

actor_first_touch is the sole acquisition source. Group by project, kind, ID, dimension and rules revision. Unknown is distinct from unbuilt coverage. FirstTouchMaintenance owns binding and repair writes.
