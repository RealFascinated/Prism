# 40 · Vote sites and the NuVotifier adapter

## Purpose

Configure allowed vote sources and display metadata. Connect NuVotifier to a source-independent vote interface. This is a later-phase step.

## Prerequisites

Merge [39](39-segments.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Game-specific tables, storing computed analytics, bulk actor ingestion, unscoped lookups and changes to old migrations.

Other integrations, rewards, proxy forwarding as a second reporter, storing voter IPs or constructing an ID from a name.

## Context

One registered Paper installation owns each site so forwarded notifications cannot create duplicate attributed votes.

```bash
set -e
ls backend/src/main/resources/db/migration/postgres | sort -V | tail -n 1
```

[NuVotifier’s Bukkit event](https://github.com/NuVotifier/NuVotifier/blob/master/bukkit/src/main/java/com/vexsoftware/votifier/model/VotifierEvent.java) exposes getVote(). [Vote](https://github.com/NuVotifier/NuVotifier/blob/master/api/src/main/java/com/vexsoftware/votifier/model/Vote.java) provides getServiceName(), getUsername() and getTimeStamp(), with no authoritative UUID. [Plugin descriptor](https://github.com/NuVotifier/NuVotifier/blob/master/bukkit/src/main/resources/plugin.yml) uses Votifier. [Delivery may be asynchronous](https://github.com/NuVotifier/NuVotifier/blob/master/bukkit/src/main/java/com/vexsoftware/votifier/NuVotifierBukkit.java).

## Tasks

1. Create R/db/migration/postgres/V<next>__minecraft_vote_sites.sql for minecraft_vote_sites only, where <next> is the next free Postgres number at merge (00-index). Use id uuid PK default uuidv7(), project_id uuid NOT NULL referencing projects(id) ON DELETE CASCADE, revision bigint NOT NULL default 1, updated_at timestamptz and site text, name text, enabled boolean and reporter_id uuid. Add UNIQUE(project_id,site) and composite FK (project_id,reporter_id) to servers(project_id,id) and index every foreign key. Use explicit nullability and CHECK constraints for bounded fields.

2. Create A/game/minecraft/vote/model/MinecraftVoteSiteRow.java and A/game/minecraft/vote/repository/MinecraftVoteSiteRepository.java. Use JpaRepository, project-qualified reads and @Modifying writes guarded by project_id, resource key and expected revision. Reject lost updates with version_conflict. Resolve the project type from ProjectRow on every request.

3. Create A/game/minecraft/vote/{controller/MinecraftVoteSiteController,service/MinecraftVoteSiteService,dto/MinecraftVoteSiteRequest,dto/MinecraftVoteSiteResponse}.java for /api/v1/projects/{projectId}/minecraft/vote-sites. Add bounded VIEW list and detail, active EDIT_SETTINGS create, update and removal with CSRF. Reject cross-project IDs. Audit via B/platform/audit/service/AuditService.java. Add F/lib/queries/vote-sites.ts and entries to F/lib/queries/keys.ts with project-qualified invalidation.

4. Validate canonical site names, bounded display text and one active reporter within this project. Extend A/game/minecraft/server/service/MinecraftServerDeletionService.java to remove linked settings. Add F/components/games/minecraft/vote-sites.tsx under F/routes/_app/$orgSlug/$projectSlug/settings.tsx for editing reporter, enabled status and name.

5. Update R/projecttypes/minecraft/pack.json and R/projecttypes/minecraft/presets/minecraft.json with player.vote and site. I/validation/ActorContextValidator.java validates declared sites and reporter using one project-scoped batch lookup. Votes never qualify as joins or activity. Update R/mcp/guide/instrumenting.md. Activate on existing projects via the staged rules revision and replay workflow.

6. Create T/analytics/game/minecraft/vote/controller/MinecraftVoteSiteEndpointTests.java covering migration startup, validation, archived reads, owner permissions, forged project, two tenants with the same key, conflicts and cascade.

7. Apply the API workflow (rules: API changes).

8. Run mcp-sync (rules: MCP changes).

9. Create C/{VoteSource,VoteObservation}.java with a normalized site, exact voting username and observed timestamp. Isolate L/NuVotifierSource.java behind optional compile-only dependency in plugins/minecraft/paper/build.gradle.kts and softdepend Votifier in plugins/minecraft/paper/src/main/resources/plugin.yml. Verify the installed implementation is NuVotifier. Only enable tested runtime combinations.

10. Use one top-level votes: false in plugins/minecraft/paper/src/main/resources/config.yml with comment “Turn on to record votes received on this server.” Update C/{PluginConfig,StatusRenderer}.java. Disabled is quiet. If enabled without a compatible plugin show “Votes idle · No vote plugin detected” and keep core reporting healthy.

11. Copy only site via getServiceName() and exact username via getUsername() from com.vexsoftware.votifier.model.VotifierEvent.getVote(). Never serialize the vote or use getAddress(). On the correct scheduler resolve exact online names to the runtime UUID. For offline names use [Server.getOfflinePlayerIfCached](https://jd.papermc.io/paper/1.21.11/org/bukkit/Server.html) and require an exact unambiguous known name. Preserve Bedrock prefixes. Skip unresolved, mismatched or ambiguous names and count skipped votes. No network lookup or fabricated offline UUID.

12. Send player.vote with site, server UUID, layer backend, player_name and typed minecraft actor at observed receipt. Use normal batch replay protection. Document that duplicate upstream callbacks lack a unique vote ID. Create plugins/minecraft/paper/src/test/java/cc/fascinated/prism/minecraft/paper/NuVotifierSourceTest.java.

## Acceptance checks

Reject an unconfigured site, wrong layer and forwarded duplicate from a non-owner. Verify server deletion clears its configuration without orphan rows.

Check async dispatch, forwarded notifications, prefixed names, offline cached, uncached and stale names, optional dependency absent, reload, status, no address in logs and server_deleted rejection.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
test "$(find backend/src/main/resources/db/migration/postgres -name '*__minecraft_vote_sites.sql' | wc -l)" -eq 1
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-40-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-40-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'vote_sites|VoteSiteRepository' backend/src/main
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd plugins/minecraft && flock "$TMPDIR/gradle.lock" ./gradlew clean build > "$TMPDIR/gradle-40-plugin.log" 2>&1)
rg -n 'VoteSource|votes:|VotifierEvent' plugins/minecraft
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-40-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-40-build.log"
```

## Hand-off

VoteSiteResponse specifies site and reporter_id. No actor votes are stored in Postgres.

VoteSource reports the same bounded player.vote event regardless of future provider. One reporter per site.
