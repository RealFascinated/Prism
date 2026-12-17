# 16 · Register servers and join domains

## Purpose

Register stable server UUIDs and editable names, link backends to their proxy and manage project domain labels and notes. The servers table and the proxy-backend lookup come from [07d](07d-minecraft-server-package.md), which moves them from [07c](07c-server-registry.md).

## Prerequisites

Merge [06c](06c-typed-dashboard-schema.md), [07d](07d-minecraft-server-package.md), [08](08-session-replay.md), [09](09-first-touch.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Game-specific tables, storing computed analytics, bulk actor ingestion, unscoped lookups and changes to old migrations.

## Context

A plugin generates a UUIDv7 once per installation. server is the resulting string on every game event and metric. Project type controls curation. Project ownership comes from authentication. B/identity/apikey/service/ApiKeyAuthenticator.java checks active keys and project archive status.

```bash
set -e
for version in 13; do test -z "$(find backend/src/main/resources/db/migration/postgres -name "V${version}__*.sql" -print)"; done
```

The authoritative acquisition dimension is join_host on network.join. actor_first_touch stores measured values. The metadata registry is optional.

## Tasks

1. Extend A/game/minecraft/server/repository/MinecraftServerRepository.java (created in 07d) with a project-qualified JpaRepository and @Modifying atomic upsert preserving first_seen and archived entries. Validate canonical UUIDv7, name 1–64 printable characters, bounded versions and allowed software from R/projecttypes/minecraft/pack.json (paper, folia, velocity). Require game_version on backends. Use server clock. Prevent cross-layer reassignment.

2. Create A/game/minecraft/server/{controller/MinecraftServerRegistrationController,dto/MinecraftServerRequest,dto/MinecraftServerResponse}.java and add the registration method to A/game/minecraft/server/service/MinecraftServerService.java (created in 07d). PUT /api/v1/servers/{id}/registration accepts Authorization Bearer SECRET only. Match exactly the machine route in B/common/{web/ApiPaths,security/SecurityConfiguration}.java for API-key handling and CSRF exclusion. Authenticate before mutation, reject PUBLIC and body project overrides. Register at startup/reload/name changes and every 5 minutes for last_seen. Never on each event. Reject archived server with server_archived and archived project with project_archived.

3. Accept an optional proxy object (id, backend) on backend registrations, sent by the Paper plugin after the proxy's link message (steps 24 and 25). Set or move the link atomically; a link to a server that is not a registered proxy of the project is rejected with invalid_server_link. A new or moved link bumps the minecraft kind revision so sessions rebuild through the normal scheduler. A backend without a link keeps proxy_id and proxy_backend empty.

4. Add A/game/minecraft/server/controller/MinecraftServerController.java for VIEW GET /api/v1/projects/{projectId}/minecraft/servers and /minecraft/servers/{id}, active EDIT_SETTINGS archive/restore with revision and CSRF. Archive hides active listing, retains names and facts. Permanent deletion is a separate asynchronous operation that preserves the tombstone. Project deletion cascades after analytical cleanup. Audit human writes. Reusing a cloned ID on the same layer conflates history and cannot be reliably detected. Document deleting the copied server.id line before startup in docs/deploy.md.

5. Add F/lib/queries/servers.ts and F/lib/queries/keys.ts for scoped registry lookups. Add the generic label registry F/lib/dimension-labels.ts (`registerDimensionLabelResolver(dimension, resolver)` and `resolveDimensionLabel(dimension, value)`). Resolve names in F/components/{variable-combobox,dashboard-panel,panel-table,time-series-chart}.tsx only through this registry. The Minecraft folder registers its server resolver from F/components/games/minecraft/server-labels.ts, imported by F/components/games/minecraft/index.ts. Keep UUIDs in selection, grouping, drill-down and structured filters. Show unresolved and archived labels explicitly. Distinguish same-name choices with software and a short ID. No schema bump.

6. Create T/analytics/game/minecraft/server/controller/MinecraftServerEndpointTests.java and F/components/games/minecraft/server-labels.test.ts for concurrent registration, secret/public/revoked keys, foreign project, archive, deleted project, stable IDs on rename, duplicate labels and a moved proxy link that bumps the minecraft kind revision. Document registration in R/mcp/guide/instrumenting.md.

7. Before any registered-server traffic, extend I/service/{IngestService,MetricSeriesResolver}.java and I/validation/RejectionCode.java. Validate registered UUIDs in one scoped batch lookup for managed server events and metrics. Reject over-cap server-labelled samples with server_series_limit instead of stripping provenance into the shared overflow fingerprint. Preserve ordinary generic metric behavior. Test indexed mixed results, no collapsed server samples and no stale IDs. Update R/mcp/guide/metrics.md.

8. Apply the API workflow (rules: API changes).

9. Run mcp-sync (rules: MCP changes).

10. Create R/db/migration/postgres/V14__minecraft_domains.sql for the `minecraft_domains` table only. Use id uuid PK default uuidv7(), project_id uuid NOT NULL referencing projects(id) ON DELETE CASCADE, revision bigint NOT NULL default 1, updated_at timestamptz and host text, display_name text nullable and notes text nullable. Add UNIQUE(project_id,host) and index every foreign key. Use explicit nullability and CHECK constraints for bounded fields.

11. Create A/game/minecraft/domain/model/MinecraftDomainRow.java and A/game/minecraft/domain/repository/MinecraftDomainRepository.java. Use JpaRepository, project-qualified reads and @Modifying writes guarded by project_id, resource key and expected revision. Reject lost updates with version_conflict. Resolve the project type from ProjectRow on every request.

12. Create A/game/minecraft/domain/{controller/MinecraftDomainController,service/MinecraftDomainService,dto/MinecraftDomainRequest,dto/MinecraftDomainResponse}.java for /api/v1/projects/{projectId}/minecraft/domains. Add bounded VIEW list and detail, active EDIT_SETTINGS create, update and removal with CSRF. Reject cross-project IDs. Audit via B/platform/audit/service/AuditService.java. Add F/lib/queries/domains.ts and entries to F/lib/queries/keys.ts with project-qualified invalidation.

13. Validate the same normalized DNS host as ingest using a shared B/common/validation/DomainNames.java extracted from I/validation/ActorContextValidator.java. Reject IPs, URI paths and reserved display text as keys. Limit names to 64 characters and notes to 2000. Render text escaped.

14. Keep metadata independent of player counts. Renaming a label never merges hosts. Removal deletes only metadata. Leave campaign and cost fields for an approved future change.

15. Create T/analytics/game/minecraft/domain/controller/MinecraftDomainEndpointTests.java covering migration startup, validation, archived reads, owner permissions, forged project, two tenants with the same key, conflicts and cascade.

## Acceptance checks

Verify monotonic last_seen, immutable first_seen, one row on repeated requests and correct display labels on historical dashboard and page data after rename.

Verify case and final-dot normalization, collisions, invalid domains, unknown grouped hosts and a view-only member.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
for version in 13; do test "$(find backend/src/main/resources/db/migration/postgres -name "V${version}__*.sql" | wc -l)" -eq 1; done
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-16-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-16-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'servers|MinecraftServerRepository' backend/src/main
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
rg -n 'domains|MinecraftDomainRepository' backend/src/main
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-16-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-16-build.log"
```

## Hand-off

MinecraftServerResponse returns id, name, software, plugin_version, game_version, first_seen, last_seen and archived_at. Stable server UUIDv7 alone is the session partition and metric label. Registration uses an API base plus /v1/servers/{id}/registration.

MinecraftDomainResponse maps host to display_name and notes. Unattributed has no editable registry key.
