# 26 · Compile distinct reach, current presence and timestamped peaks

## Purpose

Compile distinct reach, current presence and timestamped peaks.

## Prerequisites

Merge [07d](07d-minecraft-server-package.md), [13](13-session-acquisition-compiler.md), [14](14-geography.md), [15](15-actor-query-api.md), [16](16-servers-domains.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Summing gauges, switching data sources by installation, game-specific SQL handlers and dashboard definition fields.

## Context

ActorSessionSql receives published connected ranges for each declared stream at the pinned published_revision (08 SessionReader). Step 08 already applied per-visit precedence: actor-scope rows are network sessions that never count a millisecond twice per actor, and partition rows are per-server visits from the backend or, where no backend visit covers them, from the proxy. A unique actor can appear on several servers.

## Tasks

1. Add Q/compiler/ActorPresenceSql.java and register under Q/compiler/ActorQueryCompiler.java. Extend Q/dto/{QueryRequest,QueryResponse}.java with API-only presence options and Q/dto/PresenceResult.java. Use source actors, actor_kind, presence.measure and optional declared partition equality. Reject this composite output in D/validation/DashboardDefinitionValidator.java. Describe endpoint-only limits in R/mcp/guide/actors.md. Include an as_of option that can only narrow the snapshot to a previously covered instant. Bind the revision and snapshot from presence_series on subsequent requests. If the published_revision has moved past the one bound in presence_series, signal a retryable conflict and refresh the set together.

2. Implement retained_reach with exact distinct typed IDs over qualifying activity from history_from through H. Use complete daily membership plus raw boundary slices including the partial oldest day. first_observed_count uses the minimum retained qualifying timestamp before applying the requested half-open range. Count both declared streams once per actor. On partition selection use matching partition facts for all history. Do not truncate to query start. Bound total work through QueryProperties and return explicit over-budget status. Bound retained requests by the explicitly configured retained-scan budget, sized to project retention up to 1825 days, while preserving the ordinary 400-day display window in Q/config/QueryProperties.java. Reject unbounded scans.

3. Implement presence_series with one source for every topology. Network reads actor-scope rows only and counts distinct actors. A selected server reads that server's partition rows, including proxy-derived visits resolved through the `PartitionResolver` port (07d). A group_by server option returns one series per server for per-server rows; never add them into a network figure. Coalesce overlapping and adjacent ranges, clip carry-ins and combine equal-time deltas. Return CCU per bucket start, PCU per bucket and earliest exact peak_at epoch ms per bucket, plus peak and earliest timestamp over the exact selected range. No invented peak time for zero.

4. Return current count at the last covered millisecond immediately before H, independent of selected chart end, with as_of, built_at, quality and history_from. Null uncovered buckets. Use coverage bounds and stale flag based on receipt lag. Never count pending disconnected gaps. Enforce max groups, rows, memory and span. Flag stale when now−H exceeds 150 seconds. Include a test at the exact freshness boundary.

5. Implement acquisition_breakdown for a scoped retained actor set using ActorAcquisitionSql left joined once per ID to first-touch platform, country or join_host. Return exact counts, total before top-N and explicit remainder. Project-wide acquisition stays fixed under a partition membership filter. No entry observation is Unattributed for host or Unknown otherwise. Distinguish an incomplete state rebuild. Extend Q/service/{QueryService,QueryRunner}.java and add T/analytics/query/controller/ActorPresenceTests.java. For an explicit member window, restrict membership to active actors in that window before joining first-touch values. Network uses all retained membership. Server detail uses the selected chart interval.

6. Apply the API workflow (rules: API changes).

7. Run mcp-sync (rules: MCP changes).

## Acceptance checks

Use proxy plus two backends with a switching player, a backend-only hop, a Velocity-only network with two unlinked backends, a direct player and an unknown host. A player on the proxy and a backend counts once at network scope and once per server visited. Test tie edges, carry-in, UTC rollover, capped groups, archived access, stale and building coverage, filtered membership and another project. Compare exact peak instant to fixture edges.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-26-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-26-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'presence_series|ActorPresenceSql' backend/src/main
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-26-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-26-build.log"
```

## Hand-off

Generic presence.measure uses retained_reach, first_observed_count, presence_series and acquisition_breakdown on the structured query endpoint. Existing dashboard query shape is untouched.
