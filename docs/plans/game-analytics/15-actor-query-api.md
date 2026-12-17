# 15 · Expose actor queries to dashboards and the editor

## Purpose

Expose actor queries and coverage in the existing dashboard schema v20 (06c). Edit actor queries and render coverage in existing panels.

## Prerequisites

Merge [13](13-session-acquisition-compiler.md), [14](14-geography.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/dashboard-definition/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

New panel types, storing results in Postgres, raw SQL entry points or changing event share percentages.

Changing schema shape, new panel types or duplicating query semantics in the browser.

## Context

Schema 20 binds event identities and declares the `actors` shape. Q/compiler/ActorQueryCompiler.java validates internal plans for activity, cohorts, acquisition and session families. ActorSnapshotService.snapshot supplies active rules, coverage and the pinned published_revision (08). QuerySeries uses List<Double>.

F/lib/queries/analytics.ts tableQueryOf converts a single table aggregation to metrics. summedStat requests a whole-range row. Daily distincts and ratios cannot be added. Schema 20 carries actor_kind, stream, horizon_days, acquisition_dimension and acquisition_value.

## Tasks

1. Extend Q/dto/{QueryRequest,QueryResponse}.java and add Q/dto/ActorCoverageResponse.java. Add source actors and fields horizon_days, stream, acquisition_dimension and optional acquisition_value. Require actor_kind and one aggregation or metrics with compatible family and horizon. Add coverage with history_from, receipt_until, built_at, settled_through, provisional_from, revision, status, censored/estimated counts and gaps.

2. Extend Q/compiler/{QuerySource,Aggregation,QueryWindows,QueryCompiler,TableColumns}.java. Register dau, wau, mau, stickiness, new_actors, returning_actors, new_entries, returning_entries, first_seen, last_seen, cohort_size, retained_actors, retention, churn, sessions, sessions_per_actor, avg_session_ms, median_session_ms, connected_ms, active_ms, ccu and pcu. Reject event_name, metric, inner, cohort, per, property and value_buckets. Restrict filters/groups to declared partition and supported actor_id drilldown.

3. Support UTC daily 1d/auto, integer horizons 1–365 on cohort/churn family only, session series and metrics tables without interval. Require a stream the kind declares for stream-specific measures. Acquisition groups use project-wide membership across streams with stream omitted. acquisition_dimension selects a declared first-touch key or derived continent from country, never a partition. Bound grouping and all internal windows. Return 400 invalid_query for combinations with no meaning. Bind B/common/geo/Continents.java in Q/compiler/ActorAcquisitionSql.java before group limits. Include an explicit equality selector for the missing-value group in acquisition_value using a tagged present/value object rather than a magic string.

4. Keep D/validation/DashboardDefinitionValidator.java probes pure. In Q/service/{QueryService,QueryRunner}.java require VIEW, bind a single authorized snapshot, map actor plans to CompiledQuery and preserve nulls in single and multi-series and tables. Unbuilt gets building coverage, never numeric zeros. Keep existing event paths intact.

5. Validate the `actors` source and fields that 06c declares in the v20 schema, with no migration: unknown fields and API-only shapes are rejected. Mirror types, aggregation capabilities, parser and null rendering in F/lib/{aggregations,dashboards,dashboard-definition,table-data,time-series-points}.ts. Add R/mcp/guide/actors.md and M/guide/GuideTopic.java entry. Update M/preview/{PanelPreviewer,PreviewHints}.java and T/analytics/query/controller/QueryEndpointTests.java. Remove the temporary rejection of `actors` panels that 06c added, and ensure dedicated-page payloads cannot be saved by dashboard validation. Use the dashboard query schema's explicit field set in the parser.

6. No schema bump here. The v20 shape from 06c already covers `actors`. Extend T/analytics/dashboard/migration/DashboardMigratorTests.java to assert the current version is 20 and that a v20 definition with an `actors` panel validates after this step.

7. Apply the API workflow (rules: API changes).

8. Run mcp-sync (rules: MCP changes).

9. Update F/components/{source-picker,panel-editor-sheet,registry-inputs,filter-fields}.tsx and F/lib/{panel-form,dashboard-draft,aggregations,display}.ts. Offer enabled kinds from actorKindsQuery(projectId), then valid streams, measures, scopes and horizon. Clear incompatible fields on source or kind change. Restrict network active time and acquisition/partition combinations.

10. Preserve actor fields through F/lib/{dashboard-definition,dashboard-variables,queries/analytics}.ts. Wire F/components/{dashboard-panel,panel-table,time-series-chart,panel-footer}.tsx for observed-history labels, delayed/provisional results, building state, truncation and unavailable values. Use percent_unit for fractions, datetime for epoch ms and duration_ms for playtime.

11. Extend F/lib/{panel-form,dashboard-draft,dashboard-definition,queries/analytics,time-series-points}.test.ts. Exercise editing an existing panel, cancellation, save and reopen. Ensure no interpolation or summing across unavailable buckets.

## Acceptance checks

Test actors request with minecraft, stream backend, retention, horizon_days 7, interval 1d, partition eq 019b1d12-7947-7aff-8112-3ae88fabc922. Verify compiler purity, empty/immature coverage, multi-series and table semantics, unknown kinds, archived access and cross-tenant denial.

Preview D7, complete and incomplete cohorts, table first_seen, two partition filters and a proxy session. Check switching to events or metrics removes actor-only fields. Verify no exposure of prior project state.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-15-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.dashboard.*' > "$TMPDIR/gradle-15-dashboard.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-15-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'horizon_days|acquisition_dimension' backend/src/main frontend/src/lib
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.query.compiler.ActorQueryCompilerTests' --tests 'cc.fascinated.prism.analytics.query.controller.QueryEndpointTests' --tests 'cc.fascinated.prism.analytics.dashboard.migration.DashboardMigratorTests' > "$TMPDIR/gradle-15-actors.log" 2>&1)
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
rg -n 'acquisition_dimension|horizon_days' frontend/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-15-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-15-build.log"
```

## Hand-off

Schema 20 and the query endpoint share actor fields. Coverage is result metadata only. Continent derives from the static map before group truncation.

Existing panel components can present actor queries with coverage. F/lib/queries/analytics.ts remains the shared structured query path.
