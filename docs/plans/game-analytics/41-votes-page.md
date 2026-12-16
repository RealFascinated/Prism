# 41 · Vote comparison, vote depth and the Votes page

## Purpose

Compare fixed voter and non-voter cohorts without look-ahead. Build Votes as a dedicated later-phase project page. This is a later-phase step.

## Prerequisites

Merge [34](34-retention.md), [35](35-player-distributions.md), [40](40-votes-ingest.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Causal claims, per-player vote tables or top-voter lists, automatic identity matching and a page-specific endpoint.

Vote rewards, ranking external servers, registration changes and public views.

## Context

Q/compiler/SegmentCompiler.java defines bounded predicates. ActorCohortSql and ActorSessionSql operate on published typed activity. Site is event-time JSON. A vote does not establish activity.

NuVotifier emits attributed player.vote with site. The named server registry resolves server UUIDs. QueryService supports a structured segment_comparison and usual event counts.

## Tasks

1. Add Q/compiler/SegmentComparisonSql.java and integrate Q/compiler/ActorQueryCompiler.java. Extend Q/dto/{QueryRequest,QueryResponse}.java API-only segment comparison with a structured baseline event predicate, optional site equality, a fixed baseline UTC day and a 7-day outcome horizon. Keep the shared dashboard schema closed to this result.

2. Create the baseline from distinct typed actives on d. Split by existence of player.vote during d and its exact complement. Compare exact D7 return and mean connected_ms per baseline actor on days 1–7 inclusive using pinned backend ranges and all entrants, including zero-playtime participants. Preaggregate before joins. Later votes never reclassify the baseline.

3. Add sample floor, unavailable coverage and bounded grouping in Q/service/QueryService.java. Return group size, returned count, fraction and mean ms. Add T/analytics/query/controller/SegmentComparisonTests.java and update R/mcp/guide/actors.md.

4. Add two generic families to Q/compiler/ActorDistributionSql.java for any declared event: event_count_per_actor_buckets (events per actor in range, edges 1, 2, 3–5, 6–10, 11–30, 31+) and event_streak_days_buckets (longest run of consecutive UTC days with the event per actor, edges 1, 2–3, 4–7, 8–14, 15–30, 31+). Return counts per bucket only, never actor IDs. Extend T/analytics/query/controller/ActorDistributionTests.java.

5. Apply the API workflow (rules: API changes).

6. Run mcp-sync (rules: MCP changes).

7. Enable votes in R/projecttypes/minecraft/pack.json, the only page registry, with sidebar Votes, and register its component in F/components/games/minecraft/index.ts. Add guarded F/routes/_app/$orgSlug/$projectSlug/votes.tsx, F/components/games/minecraft/{votes-page,vote-comparison}.tsx and F/lib/queries/votes.ts via gameAnalyticsQuery.

8. Request events player.vote count and unique_actors with actor_kind minecraft, daily and by site. Join metadata labels from F/lib/queries/vote-sites.ts after aggregation. Request actors segment_comparison on player.vote for voter and non-voter D7, sample size and mean seven-day playtime. All cards are network scope, narrowed by the server filter. Add a Vote depth section, shown only when votes are reported (votes: true on a server): a votes-per-voter histogram and a voting-streak histogram from step 4, aggregate only.

9. Add F/lib/queries/votes.test.ts for loading, retry, no configured site, no eligible votes, incomplete cohorts, suppressed samples, archived server and unsupported pack. Offer setup only to settings editors.

## Acceptance checks

Check two votes in one day, a three-day streak broken by one missed day, histogram totals equal unique voters, late first vote, subsequent non-voter conversion, inactive voter, site scope, zero playtime, immature or small group and project isolation.

Verify later votes do not reclassify existing cohorts, group totals reconcile, sites are scoped and low samples show no percentage.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-41-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-41-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'segment_comparison|SegmentComparisonSql' backend/src/main
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd frontend && bun run generate-routes)
rg -n 'vote-comparison|player.vote' frontend/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-41-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-41-build.log"
```

## Hand-off

segment_comparison yields two mutually exclusive groups for any validated baseline event.

Votes uses standard event and actor endpoints. No dashboard schema change.
