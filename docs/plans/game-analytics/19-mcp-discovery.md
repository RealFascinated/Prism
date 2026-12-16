# 19 · Complete scoped actor discovery and dashboard authoring in MCP

## Purpose

Complete scoped actor discovery and dashboard authoring in MCP.

## Prerequisites

Merge [14](14-geography.md), [15](15-actor-query-api.md), [16](16-servers-domains.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Preset mutation tools, new token scopes, raw addresses and access to private page state.

## Context

M/tool/ListProjectsTool.java checks token project restrictions. AccessTokenScope.DASHBOARDS_READ and DASHBOARDS_WRITE exist. Custom dashboards use schema 20 (06c, with actors execution from 15). Curated views are dedicated frontend routes.

## Tasks

1. Add M/tool/ListActorKindsTool.java for list_actor_kinds as a Spring component. Require McpTransportContext first, @RequiresScope(DASHBOARDS_READ), camelCase parameters, token project checks, VIEW and ActorKindService. Include project pack, enabled status, streams, declared dimensions and supported aggregations. No settings writes. Add scoped M/tool/ListServersTool.java for list_servers on the same read scope. Return bounded registry entries with name, UUID, software and archive status so a dashboard author can select an exact UUID. Never expose secrets or deleted IDs.

2. Update M/guide/{GuideTopic,GuidePlaceholders}.java, M/support/McpProblems.java, M/preview/{PanelPreviewer,PreviewHints}.java, M/prompt/DashboardPrompts.java and R/application.yml. Guide users through project type, kind, structured query, preview, validation and save. Explain server selection, acquisition, Unattributed, unknown country, real maturity and disabled presets. Preserve instruction cap.

3. Update R/mcp/guide/{actors,instrumenting,queries,aggregations,metrics,filters-and-variables,panel-types,recipes,examples,pitfalls}.md. Test guide and live schema via M/resource/DashboardResources.java. Extend T/platform/mcp/tool/{McpReadToolsTests,McpWriteToolsTests,McpResourcesAndPromptsTests}.java and T/platform/mcp/{auth/McpEndpointTests,support/McpToolScopeTests,guide/DashboardGuideTests}.java.

4. Run mcp-sync (rules: MCP changes).

## Acceptance checks

Verify read-only cannot write dashboards, forged project IDs fail, every tagged example validates, scope checks boot and a seeded evaluator can build D7 panels without disclosing credentials.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-19-mcp.log" 2>&1)
rg -n 'list_actor_kinds|actors' backend/src/main/java/cc/fascinated/prism/platform/mcp
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-19-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-19-build.log"
```

## Hand-off

list_actor_kinds and the actors guide support custom dashboard authoring with existing scoped writes.
