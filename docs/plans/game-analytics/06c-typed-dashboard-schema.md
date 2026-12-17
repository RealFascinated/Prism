# 06c · Typed dashboard schema v20, editor, MCP and clients

## Purpose

Finish typed event identity across the dashboard definition, editor, MCP and public clients, with the one schema bump of this plan (v19 → v20).

## Prerequisites

Merge [06a](06a-ingest-actor-kind.md), [06b](06b-kind-scoped-queries.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/dashboard-definition/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Executing the `actors` source (step 15), new actor aggregations, alias inference and enabling non-generic producers before this merge.

## Context

Existing dashboards are v19. The `actors` source is additive and optional, so its shape is declared in the same v20 bump instead of a second one. Its runtime validation and rendering come in step 15.

## Tasks

1. Add `actor_kind` to event query and actor-ID variable schema properties in R/dashboard/definition.schema.json. In the same change add the optional `actors` source shape (source actors; fields actor_kind, stream, horizon_days, acquisition_dimension, acquisition_value) with no defaults. `stream` is a free slug that must match a stream the kind's pack declares. Dashboard validation rejects `actors` panels until step 15 merges, so no actors query runs before its compiler exists.

2. Add D/migration/TypedEventMigration.java (fromVersion 19). It walks each query, including inner, metrics and cohort filters, and actor_id variables. It sets kind generic only where an actor_id is compared by a field path or bound by an actor-ID variable. Strings that are merely equal to an actor_id, and unscoped unique_actors, are left unchanged. Update D/validation/DashboardDefinitionValidator.java to enforce variable and query kind agreement.

3. Change F/lib/{dashboard-definition,dashboards,dashboard-variables,panel-form,property-keys}.ts, F/components/{registry-inputs,variable-combobox,panel-editor-sheet}.tsx, F/lib/registry.ts and F/lib/queries/keys.ts for a kind selector, propagation and kind-keyed suggestions. Load GET actor-kinds through F/lib/queries/actors.ts.

4. Update M/tool/ListPropertyValuesTool.java, M/dto/McpVariable.java, M/support/DashboardOutlines.java and R/mcp/guide/{queries,filters-and-variables}.md. Run mcp-sync (rules: MCP changes), including the seeded evaluation in the rules.

5. Apply the complete v19 → v20 change in this merge, once. Raise R/dashboard/definition.schema.json properties.schema_version.const, D/migration/DashboardMigrator.java CURRENT_VERSION (19 → 20) and F/lib/dashboards.ts DASHBOARD_SCHEMA_VERSION. Register the single new pure @Component DashboardMigration (it runs TypedEventMigration). The migrator sets the version. Update starterDefinition, F/lib/{dashboard-definition,definition-schema.test}.ts, R/dashboards/{project-overview,prism-metrics,starter}.json, examples/minecraft-server/dashboard.json and validate prism-metrics-storage.json as a fragment. Check D/canonical/DashboardCanonicaliser.java fill for defaults.

6. Add the optional `actor_kind` to clients/java and clients/typescript: IngestEvent in clients/typescript/src/wire.ts with the exhaustive eventFields in clients/typescript/test/contract.test.ts, and the Java model lists in clients/java/build.gradle.kts and clients/java/src/test/java/cc/fascinated/prism/client/PrismClientTest.java. Plan the Java and TypeScript public replacements in this one release group, with no old-wire acceptance. Update the install and usage snippets in F/components/getting-started.tsx for the changed client API.

7. Run the API workflow (rules: API changes) once more so the schema and generated types include the bump.

## Acceptance checks

Named tests: `cc.fascinated.prism.analytics.dashboard.migration.DashboardMigratorTests`, `...migration.DashboardUpgradeRunnerTests`, `...validation.DashboardDefinitionValidatorTests`, `...controller.DashboardEndpointTests`, `cc.fascinated.prism.platform.mcp.*`, plus `OpenApiSpecTests`. They verify row and revision upgrades from v19, a single DashboardMigration step, stale input rejection, typed suggestion isolation and variables round-tripping.

Client tests: `bun test` and `bun run typecheck` in clients/typescript, and `./gradlew build` in clients/java.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-06c-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.dashboard.*' > "$TMPDIR/gradle-06c-dashboard.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-06c-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'actor_kind|TypedEventMigration|DashboardMigration' backend/src/main frontend/src/lib
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd clients/java && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-06c-client.log" 2>&1)
(cd clients/typescript && bun test && bun run typecheck && bun run build)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-06c-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-06c-build.log"
```

## Hand-off

Schema 20 supports typed event queries and declares the `actors` source shape. Step 15 adds its execution without another bump. Dashboards created before this merge upgrade once, from v19 to v20.
