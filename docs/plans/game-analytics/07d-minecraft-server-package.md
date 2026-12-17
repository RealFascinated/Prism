# 07d · Move the server registry into the Minecraft package

## Purpose

Move the server registry code from [07c](07c-server-registry.md) out of the generic analytics code into the Minecraft game package, rename its table to `minecraft_servers`, and define the generic partition port that the session core uses. No behaviour changes.

## Prerequisites

Merge [07c](07c-server-registry.md) first. It holds Postgres V10 `servers`. This step adds V13. V11 is step 08's `actor_publication`, and V12 is the 07e rules rewrite already in the checkout.

Follow [00-rules.md](00-rules.md), including Per-game storage. Read AGENTS.md and `.claude/skills/db-migration/SKILL.md`.

## Out of scope

Registration endpoints, registration validation, archive and restore, deletion state, server routes, pages, MCP, ClickHouse changes and any change to the lookup's result. No actor rows.

## Context

Game data lives in game-owned tables and game Java under `A/game/minecraft/`. The generic session core sees a server only through the `PartitionResolver` interface in `A/actor/service`, which `MinecraftServerService` implements. Steps 08b, 16, 26 and 28 use the new names.

```bash
set -e
test -z "$(find backend/src/main/resources/db/migration/postgres -name 'V13__*.sql' -print)"
```

## Tasks

1. Move the committed step 07c server classes with `git mv` out of the generic catalog package and rename them into the Minecraft package `cc.fascinated.prism.analytics.game.minecraft.server`: the id and row models become `A/game/minecraft/server/model/MinecraftServerId.java` and `MinecraftServerRow.java`; the repository becomes `A/game/minecraft/server/repository/MinecraftServerRepository.java`; the service becomes `A/game/minecraft/server/service/MinecraftServerService.java`. Update packages, imports and the `@Table` name to `minecraft_servers`. Keep `resolveProxyBackend(UUID projectId, String backendName)` with its behaviour unchanged.

2. Move the committed step 07c test with `git mv` to `T/analytics/game/minecraft/server/service/MinecraftServerProxyResolutionTests.java`, renamed and repackaged. Its cases do not change.

3. Create `A/actor/service/PartitionResolver.java`: an interface with `Optional<UUID> resolvePartition(UUID projectId, String partitionName)`. It returns the registered partition ID for a stream-local partition name, or empty when there is no match or the match is ambiguous. `MinecraftServerService` implements it; `resolvePartition` returns the result of `resolveProxyBackend`, so the matching query exists once.

4. Create `R/db/migration/postgres/V13__rename_minecraft_servers.sql`. It runs `ALTER TABLE servers RENAME TO minecraft_servers`, renames each V10 constraint (`servers_pkey`, `servers_project_id_fkey`, `servers_name_check`, `servers_revision_check`, `servers_proxy_link_check`, `servers_proxy_backend_check`, `servers_project_id_proxy_id_proxy_backend_key`) to the `minecraft_servers_` prefix, and renames `servers_project_id_proxy_backend_idx` to `minecraft_servers_project_id_proxy_backend_idx`. Confirm the default names with `\d servers` on the dev stack before writing the file. Never edit V10.

## Acceptance checks

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
test "$(find backend/src/main/resources/db/migration/postgres -name 'V13__*.sql' | wc -l)" -eq 1
rg -n 'resolveProxyBackend|PartitionResolver' backend/src/main/java
! rg -q 'analytics\.catalog' backend/src/main/java
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.game.minecraft.server.*' > "$TMPDIR/gradle-07d-test.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-07d-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-07d-build.log"
```

## Hand-off

`MinecraftServerService` is the only server lookup. The session core reaches it only through `PartitionResolver`. Step 08b implements the Minecraft topology on top of it; step 16 adds registration writes to the same repository and service.
