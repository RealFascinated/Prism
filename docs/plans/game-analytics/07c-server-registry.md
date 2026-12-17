# 07c · Register the server table and its proxy-backend lookup

> Moved: step [07d](07d-minecraft-server-package.md) moved this code to `cc.fascinated.prism.analytics.game.minecraft.server` (`A/game/minecraft/server`), renamed the table to `minecraft_servers` (V13) and added the `PartitionResolver` port. The names below are the original design, kept as history.

## Purpose

Create the servers registry table and the lookup that maps a proxy's backend name to the registered server UUID. The session builder (08) and presence queries (26) call this lookup directly. Registration writes, endpoints and domains stay in 16.

## Prerequisites

Merge [04](04-actor-kinds.md) first. It holds Postgres V8, and the checkout already holds V9; this step takes V10.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/db-migration/SKILL.md`.

## Out of scope

Registration endpoints, registration validation, the atomic link write, archive and restore, deletion state, server routes, pages, MCP and any ClickHouse change. No actor rows.

## Context

A backend's link to its proxy is the pair (proxy_id, proxy_backend) stored on the backend's server row. The session builder sees only the backend name in proxy events, so the lookup is by project and name. If two registered servers in one project share a proxy_backend, the name is ambiguous and the lookup returns empty rather than guessing. Archived servers still resolve so that their history stays attributed.

```bash
set -e
test -z "$(find backend/src/main/resources/db/migration/postgres -name 'V10__*.sql' -print)"
```

## Tasks

1. Create R/db/migration/postgres/V10__servers.sql for servers only. PRIMARY KEY(project_id,id) with project_id uuid REFERENCES projects ON DELETE CASCADE, id uuid supplied by plugin, name text, software text, plugin_version text, game_version text nullable for proxies, first_seen and last_seen timestamptz, archived_at timestamptz nullable and revision bigint default 1. Require non-null core fields and CHECK name length. No actor rows. Add nullable proxy_id uuid and proxy_backend text (1–64 characters, both or neither) with UNIQUE(project_id,proxy_id,proxy_backend). Add a partial index on (project_id, proxy_backend) WHERE proxy_backend IS NOT NULL for the lookup.

2. Add A/catalog/model/{ServerId,ServerRow}.java with @EmbeddedId and a field for every column of V10. Add A/catalog/repository/ServerRepository.java as a project-qualified JpaRepository with a read method for (project_id, proxy_backend). Step 16 adds the writes.

3. Create A/catalog/service/ServerService.java with `Optional<UUID> resolveProxyBackend(UUID projectId, String backendName)`. It returns the server ID when exactly one server of the project has that proxy_backend, and empty otherwise (no match, or an ambiguous match). An empty result means the name stays unattributed: the session builder keeps the backend name as the partition key and attributes no registered server.

4. Create T/analytics/catalog/service/ServerProxyResolutionTests.java with Testcontainers Postgres. Cover a linked name that resolves to its UUID, an unlinked name that returns empty, two servers of one project sharing a name that return empty, the same name in another project that is not returned, and an archived server that still resolves.

## Acceptance checks

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
test "$(find backend/src/main/resources/db/migration/postgres -name 'V10__*.sql' | wc -l)" -eq 1
rg -n 'resolveProxyBackend' backend/src/main/java
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.catalog.service.ServerProxyResolutionTests' > "$TMPDIR/gradle-07c-test.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-07c-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-07c-build.log"
```

## Hand-off

ServerService.resolveProxyBackend is the only name-to-UUID lookup. Step 08 calls it in the session builder and 26 in presence_series. Step 16 fills proxy_id and proxy_backend when a backend registers its link.
