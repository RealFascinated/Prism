# 13 · Compile sessions and acquisition

## Purpose

Compute playtime, session lengths and concurrency from published ranges. Split actor cohorts by the first observed dimension.

## Prerequisites

Merge [12](12-daily-cohort-compiler.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

Reading unpublished rows, joining raw heartbeat counts, computing sessions on demand or adding server peaks.

A property on any base actor table, query-time first-touch reconstruction, last-touch attribution and Postgres grouping.

## Context

actor_sessions is versioned by publish_revision with superseded tombstones and read through SessionReader. ActorSnapshotService.snapshot includes the pinned published_revision and max_end carry-ins.

actor_first_touch has first_state argMin of (present,value) ordered by timestamp, receipt and canonical payload, plus first_at and revision. Membership comes from ActorDailySql and ActorCohortSql. Acquisition is actor-wide across servers.

## Tasks

1. Create Q/compiler/ActorSessionSql.java and route compatible families in Q/compiler/ActorQueryCompiler.java. Bind project, kind and the snapshot's published_revision on every scan, and read through SessionReader (08). Network scope (rules: Scope) reads actor-scope rows; a partition filter or partition grouping reads partition-scope rows, which already hold the per-visit precedence from step 08. Respect retained start and H, reject unsupported dimensions. Network active playtime exists only where backend activity was clipped into the session; report it as unavailable, not zero, when a range has no backend activity.

2. For sessions and sessions_per_actor count uncensored starts in range and exact distinct starters. For avg_session_ms and median_session_ms use complete closed starts only, sum connected offsets for each session and average both middle values for even counts. Include estimated closes with coverage flags. Return the session sources present in the range (proxy, backend) so pages can explain backend-only counting. Web uses observed visit span, no active_ms.

3. For lifecycle connected_ms and active_ms clip absolute half-open ranges to each bucket including carry-ins, splitting across midnight. For ccu and pcu merge simultaneous end/start deltas before prefix sums, seed zero and include carries. CCU samples bucket start, PCU takes peak excluding the right endpoint. Exclude disconnected gaps.

4. Create T/analytics/query/compiler/ActorSessionSqlTests.java covering grouping by actor_id, partitions, bounded tables and aligned series.

5. Add Q/compiler/ActorAcquisitionSql.java. Validate one acquisition_dimension against the active ActorRules acquisition list. The attributed value is always network first touch. A partition filter narrows the actor set to actors with a visit on that partition and never changes their value. Reject a mismatched horizon or arbitrary JSON keys. Cap groups and internal work before execution. Reserve one slot for the missing-value group when capping so Unattributed cannot be dropped.

6. Within ClickHouse pin project, kind, revision, dimension, nonempty ID and retained first_at. Group states across parts with argMinMerge and min(first_at). Use a single typed ID JOIN for grouping or IN for a selected dimension value. Preserve the (present,value) distinction. A missing published key is incomplete coverage, whereas present=0 is a measured Unknown group. Use published actor_day membership for the firstActivity event to distinguish an absent entry from a missing expected state. Compare the stored first_at with H, exclude future winners and mark observations after H provisional. Never read a property from the membership relation.

7. Connect Q/compiler/{ActorQueryCompiler,ActorCohortSql}.java. Attribute new_actors, cohort_size, retained_actors and retention to each entrant’s original value. Join returns by typed ID and date, never by the return event’s host. For whole-range D7 use only mature cohorts and divide summed returned counts by summed entrants. Expose immature and truncated status. Anchor Minecraft membership to first retained qualifying activity across both streams, including direct and forwarded Paper. Left join the sole first network.join state. No observed entry maps to Unattributed or Unknown even when a backend player exists. For D+N accept distinct network.join, network.heartbeat, player.join or player.heartbeat activity. Web entry uses page_view. Keep a typed dimension expression hook for derived geographic groups.

8. Create T/analytics/query/compiler/ActorAcquisitionSqlTests.java. Inspect compiled SQL to prove no acquisition value is sourced from events or joined in application memory.

## Acceptance checks

Check median of 2 and 4 is 3, adjacent intervals peak at one, a backend-only hop counts two sessions and one player, overlapping visits count each millisecond and each player once at network scope, a partition filter counts that partition's visits, pending and censored lengths excluded, incomplete activity flagged, no data before publication.

Test A→B return credited to A, unknown first host, equal strings across projects, late winner, expired state, D7 1/2, unequal-size cohorts, an undeclared dimension and a web utm_source fixture.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
rg -n 'ActorSessionSql|median_session_ms' backend/src/main/java
rg -n 'ActorAcquisitionSql|argMinMerge' backend/src/main/java
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-13-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-13-build.log"
```

## Hand-off

ActorSessionSql supports grouped actor_id totals and normal intervals. It reads exactly one pinned published_revision for the whole request.

ActorAcquisitionSql supplies a revision-scoped relation keyed by typed ID.

Session source persistence: V59 (`actor_sessions.stream_id`, `LowCardinality(String)`, default `''`) stores the stream that wrote each session. SessionPublisher, SessionRow, SessionReader and SessionDiff carry it, and a changed stream republishes. Rows written before V59 read as `''` (unknown source) until their kind is rebuilt. Deployments rebuild by staging a rules revision for each kind, which republishes its sessions with the stream set. The stream ID is not stored in `context` JSON.
