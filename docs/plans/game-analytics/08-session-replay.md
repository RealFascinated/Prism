# 08 · Replay sessions and publish versioned session rows

## Purpose

Implement the session contract (ordered replay, precedence and range union) and the versioned session store that publication writes. Which builder fills it is ruled by step 07b.

## Prerequisites

Merge [02](02-reference-vectors.md), [04](04-actor-kinds.md), [05](05-event-storage.md), [07b](07b-session-builder-spike.md) and [07c](07c-server-registry.md) first. The 07b ruling is recorded in 00-index.md before this step starts.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`.

## Out of scope

Session IDs, per-query sessionization, actors inferred from names, acquisition columns, per-actor Postgres rows, public mutation endpoints, publishing incomplete revisions, and any per-day generation or pointer table.

## Context

ActorRules v1 declares none, inactivity or lifecycle, activity names, boundaries, grace and at most one partition property. Replay corrected UTC ms at an exclusive receipt watermark H with event time ≤ H. Inputs have no event UUID. actor_kinds holds project, revision, epoch, receipt_until, built_at, history_from and fenced.

Session rows are versioned by `publish_revision`, the sequence that the publish transaction advances (10). A reader pins one `published_revision` for a whole query and resolves each session key to its newest row at or below that revision. This replaces per-day generations: a changed day never re-copies its unchanged sessions.

```bash
set -e
test -z "$(find backend/src/main/resources/db/migration/postgres -name 'V10__*.sql' -print)"
test -z "$(find backend/src/main/resources/db/migration/clickhouse -name 'V55__*.sql' -print)"
```

## Tasks

1. (JVM builder, only if 07b rules it.) Create A/actor/service/{SessionReplay,ReplayEvent,SessionInterval,TimeRanges}.java. Stream one typed actor in order of timestamp, terminal before join then evidence, receipt and canonical payload. Carry ties and open state across pages. Count ambiguities, orphans, estimated ends and coverage loss. Return no intervals for mode none. If 07b rules native SQL, this task and tasks 2–6 are replaced by the builder from 07b.

2. Web uses qualifying page_view, web.interaction or web.heartbeat. Split at gaps ≥1800 s. Close at last evidence, keep singletons, mark open until timeout and never infer active time. A hidden tab cannot close another.

3. Lifecycle runs per declared partition and stream (rules: Sessions and visits). A join opens; a repeated join on the same stream closes the open session at the last event seen before it. An orphan heartbeat starts censored coverage. Ignore and count orphan quits. A quit closes its session as `quit` at its own time, however long the silence before it. A heartbeat after silence continues the session. Only a join, or the watermark, arriving after at least the preset idle timeout (150 s) without events closes the session as `idle` at its last event seen, never at H or now. Open observations extend only through H.

4. Freeze rejoin_grace_ms at each join (60000 default, 0–300000). Merge a quit and the next join on the same stream and partition at or below the preceding grace, preserving actual disjoint connected ranges. Mark pending while a rejoin remains possible. Never merge across servers by time gap. Activity reports represent [timestamp−window_ms, timestamp−window_ms+active_ms). Clip to connection, union overlap and adjacency, never infer missing activity.

5. Proxy stream: network.join (initial server), network.switch (from_server, to_server) and network.quit (last server, reason) form one network session per connection, with switches never splitting it; emit it at actor scope. Split the same session into proxy-derived visits at each switch and emit them at partition scope keyed by the proxy's backend name. Proxy heartbeats extend presence only, never backend activity.

6. Backend stream: player.join/quit visits at partition scope keyed by the server ID. Apply precedence per visit: a backend visit is also emitted at actor scope only when it intersects no proxy session of the actor; a proxy-derived visit is emitted only when it intersects no backend visit of the actor on the server it resolves to. Resolve proxy backend names with ServerService.resolveProxyBackend(projectId, backendName) from [07c](07c-server-registry.md). A name that resolves to no server, or to more than one, stays unattributed: its visits keep the backend name as their partition key and no registered server. Replay tests seed registered servers through ServerRepository. Actor-scope rows of one actor never count the same millisecond twice (later start excludes covered time, ties by server ID). Clip backend active ranges into covering proxy sessions. Emit only actor scope for unpartitioned kinds. Record the stream in context JSON.

7. Add R/db/migration/postgres/V10__actor_publication.sql: ALTER TABLE actor_kinds ADD COLUMN published_revision BIGINT NOT NULL DEFAULT 0. It is the only Postgres pointer. The publish transaction (10) advances it. No per-day table exists.

8. Add A/actor/service/SessionDiff.java. For one dirty actor it compares the replayed intervals with the newest stored row of each session key (project, kind, actor, scope, partition_key, started_at). It emits only changed or new versions at the new revision, and a tombstone (superseded = 1) for each stored session that vanished. An unchanged session is never written again.

9. Add R/db/migration/clickhouse/V55__actor_sessions.sql: CREATE TABLE IF NOT EXISTS actor_sessions as a plain MergeTree (never ReplacingMergeTree, never OPTIMIZE FINAL), PARTITION BY toYYYYMM(started_at), ORDER BY (project_id, actor_kind, actor_id, scope, partition_key, started_at, publish_revision). Every published and staged row stays until VersionCleanup (step 10 task 8) removes it, so no background merge can drop a version a pinned reader needs. Columns: project_id UUID, actor_kind LowCardinality(String), actor_id String, scope Enum8 (actor=1, partition=2), partition_key String (empty for actor scope), publish_revision UInt64, superseded UInt8, started_at, ended_at and written_at DateTime64(3,'UTC'), connected_ranges and active_ranges Array(Tuple(UInt64,UInt64)), active_ms UInt64, close_reason LowCardinality(String) (open and pending are encoded here), left_censored, estimated and incomplete UInt8, context JSON (declared stream), retention_days UInt16. TTL started_at + retention_days with ttl_only_drop_parts=0. Check ordered bounds.

10. Add A/actor/service/SessionReader.java. Every read takes the pinned published_revision from the snapshot, keeps rows with publish_revision ≤ pinned, takes the newest row per session key and drops superseded rows. Bind project and kind on every scan.

11. Add A/actor/service/ActorSnapshotService.java with snapshot(projectId,kind,from,to) returning rules, epoch, revision, published_revision, coverage and carry-in max_end, in one consistent read. Expose progress only via existing ActorKindResponse. Extend A/clickhouse/ProjectEventMaintenance.java to count and delete actor_sessions rows for a project.

## Acceptance checks

Named tests, each in isolated containers:
- `cc.fascinated.prism.analytics.actor.service.SessionReplayTests` (only if the JVM builder is ruled): 59/60/61 s, exactly 30 min, same-ms order, late bridges, midnight idle, zero length, missing quit, split pages and late join repair. Active ≤ connected ≤ elapsed.
- The topologies, each asserting network sessions, per-server visits and distinct players: proxy only (join, switch and back, quit = one network session and three visits; rejoin inside grace is one session, beyond it two); backend only (lobby to survival is two visits and two network sessions; overlapping visits count each millisecond once); both (proxy authoritative at network scope; equal timestamps resolve to the authoritative source); proxy added or removed mid-history; proxy crash or orphan (closes at the next join or 150 s after the last event).
- `cc.fascinated.prism.analytics.actor.service.SessionDiffTests`: an unchanged replay writes zero rows; a changed session writes one new version; a vanished session writes one tombstone.
- `cc.fascinated.prism.analytics.actor.service.ActorSnapshotTests`: a reader pinned to revision N never sees a version above N, superseded rows stay hidden, and another project's rows are untouched.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
rg -n 'SessionDiff|SessionReader|ActorSnapshotService' backend/src/main/java
test "$(find backend/src/main/resources/db/migration/postgres -name 'V10__*.sql' | wc -l)" -eq 1
test "$(find backend/src/main/resources/db/migration/clickhouse -name 'V55__*.sql' | wc -l)" -eq 1
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.actor.service.*' > "$TMPDIR/gradle-08-test.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-08-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-08-build.log"
```

## Hand-off

The builder streams ReplayEvent into SessionInterval rows (or the 07b builder does). SessionDiff turns them into versioned rows. ActorSnapshotService.snapshot pins one published_revision and coverage for the whole query. Writes at a new revision are invisible until 10 advances the pointer.
