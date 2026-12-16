# 06b · Query events and variables by actor kind

## Purpose

Make the structured query compiler kind-safe: every explicit actor identity is bound to one kind, and no cohort, reach or share joins across kinds.

## Prerequisites

Merge [04](04-actor-kinds.md), [05](05-event-storage.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`.

## Out of scope

Dashboard schema and definition validation (06c), the frontend selector (06c), MCP tools (06c), new actor aggregations and changing the meaning of arbitrary JSON keys.

## Context

events now has actor_kind default generic and actor_id default empty (05). events_hourly has neither, so rollups must not answer identity-dependent queries. Q/compiler/QueryCompiler.java uses bare actor_id for cohort membership and denominators. Q/service/QueryService.java resolves enabled kinds with ActorKindService. Dashboards are still schema v19 here; 06c raises them.

## Tasks

1. Extend Q/dto/QueryRequest.java with optional actor_kind. In Q/compiler/{QueryCompiler,FilterSql,TableColumns}.java bind it in main, inner, table, cohort, distinct and share denominator scans. Require a kind wherever actor_id is explicitly used, including nested filters, properties, metrics and groups. Reject kinds on usage or metrics. Disable answerableFromRollup for every identity dependency.

2. Use nonempty (actor_kind, actor_id) tuples in unscoped cohort IN, uniqCombinedIf reach and exact share numerator and denominator. Preserve existing percentage units. Q/service/QueryService.java checks VIEW and resolves enabled kinds. Keep validation probes pure. Extend Q/controller/QueryController.java propertyValues, QueryService.propertyValues and QueryCompiler.compileValueSuggestions with the kind, required for actor_id.

3. Run the API workflow (rules: API changes) so QueryRequest and the propertyValues parameters appear in backend/openapi.json, and run `(cd frontend && bun run generate:api)` so F/api/schema.d.ts matches. No UI changes here.

## Acceptance checks

Named tests (`cc.fascinated.prism.analytics.query.compiler.QueryCompilerTests`, `cc.fascinated.prism.analytics.query.controller.QueryEndpointTests`) cover:
- the same ID under two kinds gives no cross-kind cohort match, no rollup answer, and the correct denominator;
- missing kind errors on every explicit actor_id path, including nested filters and groups;
- kind on usage or metrics is rejected;
- propertyValues for actor_id is isolated by kind;
- another project's identical ID never matches.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-06b-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.query.compiler.QueryCompilerTests' --tests 'cc.fascinated.prism.analytics.query.controller.QueryEndpointTests' > "$TMPDIR/gradle-06b-query.log" 2>&1)
rg -n 'actor_kind' backend/src/main/java/cc/fascinated/prism/analytics/query
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-06b-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-06b-build.log"
```

## Hand-off

actor_kind is a top-level query binding that every identity-dependent scan requires. The dashboard definition and clients adopt it in 06c.
