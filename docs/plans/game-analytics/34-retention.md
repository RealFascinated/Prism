# 34 · Retention matrix, return KPIs and the Retention page

## Purpose

Compile generic curves and period cohorts in structured queries. Build the Retention route with curves and a cohort table. This is a later-phase step.

## Prerequisites

Merge [33](33-release-rehearsal.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

New dashboard panel or definition fields, dedicated page endpoints, predictive models and lifetime claims.

Dashboard panel types, local recomputation from raw events, client SQL or imputing unknown outcomes.

## Context

Q/compiler/ActorCohortSql.java computes exact D+N by typed actor. ActorAcquisitionSql joins actor_first_touch for join_host, country and platform. The existing response has series, tables and histogram cells. An acquisition-period matrix needs row dates, offset columns, denominators and maturity.

gameAnalyticsQuery(projectId,request) posts typed structured requests. A cohort_matrix row includes acquisition period, split, entrants, eligible, returned and fractions by offset. Curves have exact, rolling-through-N and consecutive-day survival definitions.

## Tasks

1. Extend Q/dto/{QueryRequest,QueryResponse}.java with a structured cohort_matrix request and Q/dto/CohortMatrix.java response for source actors and aggregation retention_curve. Define period day/week (Monday UTC)/month, variant exact/rolling/survival, horizon_days N 1–365, minimum_cohort default 20 and optional split key. Return rows of period_start, split, entrants, eligible counts, returned counts and nullable fractions for offsets 0..N. Keep this result API-only by explicitly rejecting matrix options in dashboard validation. No shared schema change.

2. Create Q/compiler/RetentionMatrixSql.java under ActorQueryCompiler. Anchor each entrant to first retained qualifying activity. Day zero is 1. Exact means active on d+k. Rolling means any return in [d+k,d+N]. Survival means active on every date from d through d+k. Compute each offset against each member’s actual start day before grouping. For weekly and monthly rows require a complete acquisition period. Suppress small groups before ranking. Null immature cells until all contributing dates plus lateness are settled, rolling through N. Never average daily percentages. Use seven days allowed lateness after the last required UTC date ends. Suppress a point if total eligible players fall below the configured minimum.

3. For declared acquisition keys use only ActorAcquisitionSql. For server and client version use a declared baseline-event property on the first backend join, server or client_version respectively. Keep game_version as server version. Unknown when unavailable. Never infer client_version. Add split allowlist to R/projecttypes/minecraft/presets/minecraft.json and provide revisioned activation for installed rules. Enforce scope in every subquery, separate backend scope from network acquisition and limit periods × offsets × groups using Q/config/QueryProperties.java. Expose client_version only when a validated producer supplies it. Until step 36 ships, client_version is optional: unknown for every entrant and shown as unavailable. client_version comes from network.join (step 36); game_version is the server's version and never stands in for it.

4. Add return KPIs to the cohort_matrix response: for D1, D7 and D30 (and any requested offset) return returned, lost and pending counts. Pending holds entrants whose window is still open; a KPI whose cohort is wholly pending returns null and never 0% or a partial rate. Add cohort filters on the request: acquisition source (join_host), country and platform (java, bedrock) through ActorAcquisitionSql, and the first-session group dropped_off (closed first network-scope session shorter than 600000 ms, from published actor_sessions) versus stayed; step 35 reuses this definition.

5. Extend Q/service/{QueryService,QueryRunner}.java for typed rows and coverage. Add average_return_interval_ms as the mean of positive gaps between consecutive distinct active UTC dates per returning actor, averaged equally across qualifying actors. Document the units. Keep new matrix-only measures out of the dashboard compiler allowlist. Add T/analytics/query/controller/RetentionMatrixTests.java and update R/mcp/guide/actors.md with supported custom dashboard measures only.

6. Apply the API workflow (rules: API changes).

7. Run mcp-sync (rules: MCP changes).

8. Register retention in R/projecttypes/minecraft/pack.json, the only page registry, for sidebar Retention, and its component in F/components/games/minecraft/index.ts. Create F/routes/_app/$orgSlug/$projectSlug/retention.tsx guarded by guardPackPage and F/lib/queries/retention.ts. Keep day/week/month, split, filters, horizon and variant in validated search state next to gamePageSearchSchema; the minimum cohort size is fixed at 20.

9. Create F/components/games/minecraft/{retention-page,retention-curve,cohort-table}.tsx using F/lib/echarts.ts and accessible table markup. Issue actors minecraft retention_curve with cohort_matrix, and average_return_interval_ms separately. Network scope by default; the server filter narrows cohorts to players who visited that server. Above the curve show the return KPIs D1, D7 and D30 as returned, lost and Pending. Offer filters and splits for join_host, country, platform, dropped off within 10 minutes, baseline server and observed client_version, with filter chips and counts. Show unavailable dimensions as unavailable, including the client_version split until step 36 ships. Add a short “How this is counted” box: day 0 is the first day seen, a return is any activity on day N, cohorts under 20 players are hidden, and open windows show Pending.

10. Show offsets 0..N, eligible sample sizes, day/week labels, exact D1/7/30, weighted full curve, survival and bounded rolling variants. Display return interval in days. Distinguish loading, retry, no entrants, insufficient sample, outside history, immature and measured zero. Add F/lib/queries/retention.test.ts and F/lib/cohort-table.test.ts for new F/lib/cohort-table.ts.

## Acceptance checks

Hand-check D0, D1 miss and D3 return for each variant, returned + lost + pending = entrants, a wholly open D30 shows Pending, monthly periods, each filter, the dropped-off group, a cross-week cohort, D7=1/2 at minimum 2, suppressed groups, truncated history, disjoint projects, over-budget grid, missing client version (optional until step 36) and null denominator.

Verify accessible keyboard and small-screen table, weighted percentages with unequal rows, unchanged empty cells, correct boundary labels and network-to-backend switching. Generic deep links fail.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-34-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-34-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'cohort_matrix|retention_curve' backend/src/main
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd frontend && bun run generate-routes)
rg -n 'retention_curve|cohort_matrix' frontend/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-34-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-34-build.log"
```

## Hand-off

Structured POST /api/v1/projects/{projectId}/query returns cohort_matrix. Custom dashboards retain schema 20. Average return interval is a separate bounded actor result.

Retention is a dedicated page with typed result components. No stored dashboard changes.
