# 28 · Delete a server's events and metrics online

## Purpose

Let an owner delete one server's raw events and server metrics without downtime, and block its ID for good.

## Prerequisites

Merge [16](16-servers-domains.md), [19](19-mcp-discovery.md), [27](27-network-server-pages.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Deleting or rebuilding sessions (`actor_sessions`, including partition rows with `context.server`), `actor_day`, `actor_first_touch`, `events_hourly`, traits or any other actor-level derived data. A project or ingest pause, builder fencing, downtime, restoring a deleted ID and per-actor erasure. Session close (quit, next join, or idle after 150 s at a join or the watermark) and publication continue during the job.

## Context

A server is a plugin-generated UUIDv7. Managed events carry `properties.server`; server telemetry lives in `metric_series` (`labels['server']`) with `metric_samples`, `metric_buckets` and their `_5m`, `_1h` and `_1d` rollups. Derived actor data keeps player counts, retention, sessions and acquisition intact after deletion; per-server breakdowns from session context keep working and label the server "Deleted server (name)".

ClickHouse `ALTER TABLE … DELETE` rewrites only the data parts that contain a matching row, but events sort by project, day, event and actor, not by server. A JSON-path predicate therefore reads every part of the project. Step 28 adds a server dimension so that the mutation can prune by granule.

```bash
set -e
test -z "$(find backend/src/main/resources/db/migration/postgres -name 'V14__*.sql' -print)"
test -z "$(find backend/src/main/resources/db/migration/clickhouse -name 'V59__*.sql' -print)"
```

## Tasks

1. Add R/db/migration/postgres/V14__minecraft_server_deletion.sql altering minecraft_servers only: deletion_state, deletion_stage, deletion_requested_at, completed_units, total_units, last_error_code, deletion_job_id and deleted_at. Keep name and versions on the tombstone. No lease columns: the job's single execution comes from db-scheduler. Map them in A/game/minecraft/server/model/MinecraftServerRow.java with @Modifying compare-and-set transitions in A/game/minecraft/server/repository/MinecraftServerRepository.java.

2. Extend A/game/minecraft/server/{controller/MinecraftServerController,service/MinecraftServerService,dto/MinecraftServerResponse}.java and add A/game/minecraft/server/dto/DeleteMinecraftServerRequest.java. POST /api/v1/projects/{projectId}/minecraft/servers/{id}/deletion requires active EDIT_SETTINGS, CSRF, the exact current name and revision. In one transaction mark the server deleting, audit the request and enqueue a durable project-scoped db-scheduler job. Repeated requests return the same job. GET detail reports the stage and progress. No restore and no upsert over a deleting or deleted server.

3. Tombstone first. From the moment the server is marked deleting, MinecraftServerService registration, I/service/IngestService.java and metric ingest reject the ID (canonical UUID, any casing, any event name or kind, mixed batches indexed) with the stable code server_deleted in I/validation/RejectionCode.java. The check extends the one scoped batch lookup from step 16 task 7 with the deletion state, so each batch still makes one indexed `servers` query for its distinct server IDs, never one per event. No in-memory cache is added by default. Step 32 measures the ingest p99 with this lookup. Only if that measurement misses the owner's ingest budget may the owner approve a small per-project set, refreshed on the tombstone write, with the drain in task 4 closing the visibility race. J/delivery/{ConnectionState,DeliveryMonitor}.java map it to a terminal SERVER_DELETED state; C/{StatusRenderer,AdminNotifier}.java show "This server was deleted in Prism. Remove its server ID line from the config to add it again as a new server." The plugin never re-registers or rotates the ID on its own. Update clients/java/README.md, F/components/getting-started.tsx and R/mcp/guide/instrumenting.md before Java 0.3.0 ships.

4. Create A/game/minecraft/server/service/MinecraftServerDeletionService.java and A/game/minecraft/server/task/MinecraftServerDeletionTasks.java running these resumable stages, persisting stage and units before each advance and resuming on startup: wait until the ingest buffers and async inserts that accepted data before the tombstone have flushed, remove raw events, remove server metrics, verify, mark deleted. Other servers, the project and its builders keep running throughout.

5. Raw events, one mutation per project at a time. Add R/db/migration/clickhouse/V59__events_server_id.sql as one ALTER TABLE statement: ADD COLUMN IF NOT EXISTS server_id Nullable(UUID) MATERIALIZED (the UUID parsed from the native `properties.server` path, NULL when absent or not a UUID; verify the expression in containers), and ADD INDEX IF NOT EXISTS idx_events_server_id server_id TYPE bloom_filter GRANULARITY 4 in the same statement, because the migrator runs one statement per file. Adding the column is metadata-only. Parts written before it exists have no stored value, so before the first delete the stage runs MATERIALIZE COLUMN server_id and MATERIALIZE INDEX idx_events_server_id once, records their mutation IDs and waits for them in system.mutations, unless they already show done. Step 32 measures the delete with and without that materialization finished. Then run ALTER TABLE events DELETE WHERE project_id = {project} AND server_id = {server} SETTINGS mutations_sync = 0 through A/clickhouse/ClickHouseMutations.java, covering traits and votes. Record each mutation ID and wait on system.mutations until is_done, failing the stage on latest_fail_reason.

6. Remove server metrics in A/clickhouse/MetricDataMaintenance.java: select exact (metric, fingerprint) pairs from metric_series by labels['server'] following MetricDataFilter.java, delete metric_samples, metric_buckets and their _5m, _1h and _1d rows, verify zero points, then delete the series last so a fingerprint stays mappable while any rollup remains.

7. Verify: zero events and zero metric points or series for the server in this project, and unchanged actor_sessions, actor_day, actor_first_touch and events_hourly row counts. Then set deleted_at and audit completion without copying the server name into the audit payload. The tombstone stays while the project exists.

8. Label references: queries and the Minecraft server label resolver (F/components/games/minecraft/server-labels.ts, registered in the label registry) render a tombstoned server as "Deleted server (name)" in session breakdowns, filters and tables; the Servers list moves it to a Deleted group with no actions. Extend docs/deploy.md with what deletion removes and keeps.

9. Add F/components/games/minecraft/server-danger-zone.tsx to the server detail page (EDIT_SETTINGS only). The confirm dialog requires the current name and states in plain words what is deleted ("This server's events and server metrics") and what stays ("Player counts, sessions, profiles, retention and first-entry details stay available under Deleted server (name)"). After submit show the stage list and progress while visible and a retry action on failure, then invalidate server lists and server analytics.

10. Apply the API workflow (rules: API changes) and run mcp-sync (rules: MCP changes).

11. Create T/analytics/game/minecraft/server/controller/MinecraftServerDeletionTests.java and F/lib/queries/server-deletion.test.ts: crash and resume at every stage, an insert accepted just before the tombstone, rejections after it, retry, wrong name, stale revision, unauthorized requests and another project with the same UUID.

## Acceptance checks

Named tests (`MinecraftServerDeletionTests`, the MCP package, `OpenApiSpecTests`) cover every stage crash, the in-flight insert before the tombstone, the rejection after it, and the batch lookup (one query per batch, asserted with the query counter).

Two servers share a player and only the deleted server has a second player. After deletion: zero raw events and metrics for that server; both players still count, with the same sessions, retention, first entry and PCU; per-server session breakdowns show "Deleted server (name)"; the other server keeps ingesting and its pages update during the job; the plugin gets server_deleted and stops; another project with the same UUID is untouched.

Step 32 measures and reports: the mutation time, bytes read and rewritten, parts rewritten, job duration, and the surviving server's ingest latency during the job, for the 01 dataset with and without MATERIALIZE COLUMN finished.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
test "$(find backend/src/main/resources/db/migration/postgres -name 'V14__*.sql' | wc -l)" -eq 1
test "$(find backend/src/main/resources/db/migration/clickhouse -name 'V59__*.sql' | wc -l)" -eq 1
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-28-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.game.minecraft.server.*' > "$TMPDIR/gradle-28-test.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-28-mcp.log" 2>&1)
(cd clients/java && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-28-client.log" 2>&1)
(cd clients/minecraft && flock "$TMPDIR/gradle.lock" ./gradlew clean build > "$TMPDIR/gradle-28-plugin.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'server_deleted|ServerDeletion|server_id' backend/src/main clients/minecraft clients/java/src
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-28-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-28-build.log"
```

## Hand-off

V14 tombstones outlive the data. V59 adds the server dimension for the mutation. Later server-scoped metadata (vote sites, annotations, alert rules) adds a cleanup stage to MinecraftServerDeletionService; nothing actor-level is ever deleted by it.
