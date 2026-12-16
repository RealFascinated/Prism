# 30 · Retire the simulator after replacing its test coverage

## Purpose

Retire the simulator after replacing its test coverage.

## Prerequisites

Merge [15](15-actor-query-api.md), [22](22-typescript-client.md), [29](29-plugin-smoke.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`, `.claude/skills/run-benchmarks/SKILL.md`.

## Out of scope

Removing examples/metrics, editing prior migrations, copying the simulator into the plugin or recreating packaged dashboards.

## Context

examples/minecraft-server contains a simulation, backfill, scripts/create-dashboard.ts and dashboard.json. T/analytics/dashboard/validation/DashboardDefinitionValidatorTests.java refers to the example. Server, Players and Domains are handmade routes.

## Tasks

1. Extend benchmarks/seed/actors.ts with small deterministic direct, proxy-only, combined, web, D7 and late-event fixtures matching clients/test-vectors/actors.json. Create benchmarks/runner/game-pages.test.ts for the supported structured query shapes and hand-check expectations.

2. Move the existing example-specific assertions in T/analytics/dashboard/validation/DashboardDefinitionValidatorTests.java to genuine shared definition fixtures and keep overview, starter, admin and storage-fragment validation. Add T/analytics/query/controller/GameAnalyticsQueryTests.java for every page query against empty and populated projects. Preserve current version and panel validation coverage.

3. Remove examples/minecraft-server in the implementation merge only after replacement tests pass. Update docs/dev.md, clients/minecraft/README.md, F/components/getting-started.tsx and R/mcp/guide/instrumenting.md to point to the two jars and deterministic fixtures. Confirm the metrics example still builds against the client API.

4. Run mcp-sync (rules: MCP changes).

## Acceptance checks

No remaining dependency on the removed directory. Confirm both SDK READMEs and snippets agree, all shared dashboards validate and web/mixed fixtures yield expected coverage.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-30-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
(cd benchmarks && bun install && bun test runner)
rg -n 'actors.json|minecraft' benchmarks/seed/actors.ts docs/dev.md
test ! -e examples/minecraft-server
! rg -n 'examples/minecraft-server' backend/src docs/dev.md frontend/src
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-30-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-30-build.log"
```

## Hand-off

The codebase now tests shared custom dashboards and actor page queries independently. Subsequent shape bumps update only shipped current documents.
