# 35 · Activity distributions and Players additions

## Purpose

Add session distributions and activity grids to the generic compiler. Add first-session, playtime and retention comparisons to Players. This is a later-phase step.

## Prerequisites

Merge [33](33-release-rehearsal.md), [34](34-retention.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Game-specific endpoints, inferred playtime, new stored panel types and copying actor facts to Postgres.

New navigation destinations, dashboard schema changes or ranking by volume alone.

## Context

Published actor_sessions are half-open, pinned to one published_revision and available at actor or partition scope. Session lengths sum connected ranges and exclude disconnected grace. A single row per actor is required before playtime bucketing.

F/routes/_app/$orgSlug/$projectSlug/players.tsx is the guarded Players sidebar destination. gameAnalyticsQuery handles source actors. API-only distribution and cohort_matrix results already include coverage.

## Tasks

1. Add Q/compiler/ActorDistributionSql.java using ActorSessionSql and typed snapshot bounds. Add an API-only distribution object to Q/dto/QueryRequest.java and Q/dto/ActorDistribution.java in Q/dto/QueryResponse.java with ordered edges, counts, eligible population, censored count and nullable grid cells. Enforce explicit family, group and bucket budgets. Reject these options in shared dashboard validation.

2. Implement first_session_ms_buckets on first observed starts in range, closed complete only, inclusive lower edges and an open final bucket. Use thresholds 1/5/10/15/30/60 min. Return early_dropoff as connected length strictly below 600000 ms (left within 10 minutes) divided by eligible first sessions; the same definition as step 34's dropped_off filter. Exclude left-censored, pending, open and incomplete starts. Flag estimated closes.

3. Implement second_session_gap_ms from first settled end to next start with a fixed 7-day follow-up, mature first-session population and separate no-second count. Implement playtime_ms_buckets by summing clipped connected ranges per typed actor before bucketing. Compute activity_grid by splitting connected ranges at UTC hour boundaries and grouping by weekday and hour over requested dates, reporting observed-hour exposure.

4. Wire through Q/compiler/ActorQueryCompiler.java and Q/service/{QueryService,QueryRunner}.java. Document API-only result shapes in R/mcp/guide/actors.md. Add T/analytics/query/controller/ActorDistributionTests.java for half-open bounds, stream selection, denied scope and limits.

5. Apply the API workflow (rules: API changes).

6. Run mcp-sync (rules: MCP changes).

7. Extend F/lib/queries/players.ts to request first_session_ms_buckets, early_dropoff, second_session_gap_ms, playtime_ms_buckets and activity_grid for the page range at network scope, narrowed by the server filter. Keep existing new_actors/returning_actors series. Request mature D7 exact retention_curve separately split by country and join_host across the whole project.

8. Extend F/components/games/minecraft/players-page.tsx with new F/components/games/minecraft/{session-distribution,activity-grid,retention-ranking}.tsx. Show the Dropped off (left within 10 minutes) group with its rate and eligible count, time to second session with no-second and pending separately, playtime buckets and an accessible weekday × hour grid that fills its card height. Rank top countries and domains by settled returned/eligible ratio with sample floor and deterministic ties. Preserve Unattributed and Unknown.

9. Use section loading, retry, empty, too-small and immature states. Show unavailable for proxy-only playtime splits that need backend activity. Update F/lib/queries/players.test.ts and add F/lib/retention-ranking.test.ts for new F/lib/retention-ranking.ts.

## Acceptance checks

Test exactly ten minutes, two disjoint ranges in one session, reconnect versus second session, no follow-up yet, midnight and week boundary, actor union across servers and suppressed unbuilt periods.

Check 10-minute boundary, weekend rollover, low-volume 100% groups, no mature cohort, unsupported proxy-only playtime and distinct project changes.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-35-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-35-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'activity_grid|early_dropoff' backend/src/main
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
rg -n 'activity_grid|early_dropoff' frontend/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-35-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-35-build.log"
```

## Hand-off

distribution selects first_session_ms_buckets, early_dropoff, second_session_gap_ms, playtime_ms_buckets or activity_grid. Responses carry counts and coverage alongside buckets.

Additional Players sections consume generic typed query results only.
