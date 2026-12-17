# 03 · Add project types, their packs and the type picker

## Purpose

Load validated project packs and actor presets from resources. Persist a single project type and expose pack discovery. Add the project creation picker and typed pack queries.

## Prerequisites

Merge [01](01-baseline.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Database rows, game-specific code branches, live registry entries, mutable user scripts and linking actors.

Changing a project type after creation, per-game tables or automatic kind activation.

Type conversion, game pages, new routes and edits to organisation creation behaviour.

## Context

A project has one pack identifier. A kind is an immutable identity namespace. The two may share a spelling but serve different purposes. Existing B/common/validation/PropertyKeys.java governs property names.

P/repository/ProjectRepository.java uses insertIfAbsent for internal provisioning. P/dto/ProjectResponse.java maps through of. B/platform/mcp/tool/ListProjectsTool.java maps ProjectListing separately.

```bash
set -e
for version in 7; do test -z "$(find backend/src/main/resources/db/migration/postgres -name "V${version}__*.sql" -print)"; done
```

F/components/create-project-dialog.tsx posts directly to /api/v1/orgs/{orgId}/projects. F/components/create-named-dialog.tsx shares the name and slug form with other flows.

## Tasks

1. Create R/projecttypes/{generic,minecraft}/pack.json and new A/pack/{ProjectPack,PackRegistry,PackValidator}.java. Load immutable classpath data at startup. Expose require(type) and list(). Validate unique slugs, display labels, the pack's page IDs, preset references, catalogue names, kinds, and label keys. Each pack registers its own pages in its `pack.json`; `PackRegistry` scans `R/projecttypes/*/pack.json` at startup, so a new pack needs no Java change. Start page lists empty until their consumers ship.

2. Create R/projecttypes/generic/presets/{generic,web}.json, R/projecttypes/minecraft/presets/minecraft.json and A/actor/model/ActorRules.java plus A/actor/service/ActorRulesValidator.java. Version 1 stores label, kind matching ^[a-z][a-z0-9_]{0,31}$, key types, activity set, mode, event roles, durations, optional single partition, secondary bindings such as team, identity format and required flat context. Reject unknown fields, unsafe keys, role conflicts and unbounded lists. Use predefined validators only.

3. Offer generic and web in generic, generic and minecraft in minecraft. Generic permits PUBLIC and SECRET business activity with mode none. Web permits origin-checked PUBLIC and SECRET, inactivity gap 1800 s, page_view, web.interaction and web.heartbeat. Minecraft requires SECRET, canonical UUID string, player_name and server containing the installation’s canonical UUIDv7. Partition by server. Lifecycle uses player.join, player.heartbeat and player.quit, 60 s evidence grace and join/heartbeat activity. Reserve prism.actor_traits outside activity.

4. Declare acquisition keys per rule with at most four unique scalar strings, validator and max length. Use join_host (DNS, 253) and utm_source (printable, 128). Populate the Minecraft event catalogue including player.death, traits and lifecycle. Declare minecraft.* gauges online, tps, mspt, region_tps_min, heap_used_bytes, loaded_chunks, entities, world_chunks, world_entities, mobs, world_size_bytes with server plus world or type only where applicable.

5. Create T/analytics/pack/PackRegistryTests.java with a synthetic third pack loaded unchanged by code. Test invalid rules, duplicate catalogue IDs, bad acquisition limits and missing references.

6. Declare streams as free pack slugs: `backend` (player.join/heartbeat/quit, `movesPartition: false`) and `network` (network.join/heartbeat/quit, `movesPartition: true`, since a switch moves the player between backends). The core reads only each slug and its flag. Network sessions accept proxy-layer lifecycle only. network.join is the sole `firstActivity` event and acquisition trigger, including direct Paper’s entry observation. Add network.switch and minecraft.proxy_online. Proxy events name backends with to_server and from_server (rules: Sessions and visits); server is always the reporting plugin's ID. Declare country (ISO alpha-2) as an `enriched` field alongside join_host on network.join and alongside utm_source on web page_view, and `client_ip` as a `transient` SECRET field on network.join only (rules: Geography). Layers are free strings each event declares in the pack; enforce the declared layer for each event. Keep network entry activity and backend activity distinct when counting joins, deduplicate typed IDs for reach.

7. Declare platform on network.join (java or bedrock) and include it among bounded first-touch dimensions. Only the entry owner reports it. Declare optional fields by preset rather than a game switch in ingest.

8. Add R/db/migration/postgres/V7__project_type.sql with ALTER TABLE projects ADD COLUMN type text NOT NULL DEFAULT 'generic' and a slug syntax CHECK. Membership comes from PackRegistry.require(type), so adding a pack needs no enum migration.

9. Map the non-null type in P/model/ProjectRow.java. Extend P/dto/{CreateProjectRequest,ProjectResponse}.java, P/controller/ProjectController.java and P/service/ProjectService.java. Omitted create type means generic. Reject blank or unknown values with invalid_project_type. Include type in create, get, update, archive and list responses. Leave UpdateProjectRequest without a type mutation. Verify internal inserts use the SQL default.

10. Add A/pack/controller/PackController.java and A/pack/dto/{ProjectTypeResponse,ProjectPackResponse}.java. Serve signed-in GET /api/v1/project-types for IDs and labels and VIEW GET /api/v1/projects/{projectId}/pack from the stored type for curated page IDs, presets, event and metric descriptors. Return no secrets or other projects’ data.

11. Extend M/dto/McpProject.java and M/tool/ListProjectsTool.java with type and update M guide workflow.md under R/mcp/guide. Add type to F/lib/entities.ts and its tests. Extend T/tenancy/project/controller/ProjectEndpointTests.java and T/platform/mcp/tool/McpReadToolsTests.java.

12. Apply the API workflow (rules: API changes).

13. Run mcp-sync (rules: MCP changes).

14. Add F/lib/queries/packs.ts using F/lib/api.ts and F/lib/api-request.ts requireData for GET /api/v1/project-types and GET /api/v1/projects/{projectId}/pack. Add project-keyed entries in F/lib/queries/keys.ts. Use F/lib/entities.ts toProject and generated schemas.

15. Give F/components/create-named-dialog.tsx an optional form content slot. Render a labelled keyboard-accessible type select in F/components/create-project-dialog.tsx from the returned list. Select generic initially, reset on reopen, preserve edits on error, disable submission with retry on discovery failure and pass type in the create body.

16. Extend F/lib/entities.test.ts and add F/lib/queries/packs.test.ts for round-trip mapping, isolation and unknown type display. Confirm org list invalidation and existing navigation after create.

## Acceptance checks

Boot with both manifests and reject malformed fixtures before use. A generic pack has no game pages. Unknown types never select a default pack.

Exercise populated V6 upgrade, internal and omitted-type creates, explicit minecraft, unknown type, archived VIEW, forbidden access and token-restricted listings. Verify packs do not create observed event names.

Manually create each type, reopen the dialog, change projects, simulate discovery failure and verify org creation still has two fields.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
rg -n 'join_host|utm_source|minecraft.online' backend/src/main/resources/{actors,packs}
for version in 7; do test "$(find backend/src/main/resources/db/migration/postgres -name "V${version}__*.sql" | wc -l)" -eq 1; done
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-03-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-03-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'project-types|invalid_project_type|ADD COLUMN type' backend/src/main
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
rg -n 'project-types|projectPackQuery' frontend/src/lib
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-03-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-03-build.log"
```

## Hand-off

PackRegistry.require(String type) returns ProjectPack with presets, pages, events and metrics. ActorRules is the versioned JSON representation copied on activation.

ProjectResponse.type is a string. ProjectTypeResponse has type and label. ProjectPackResponse carries type and its curated lists.

New projectTypesQuery() and projectPackQuery(projectId) in F/lib/queries/packs.ts expose the server’s catalogue.
