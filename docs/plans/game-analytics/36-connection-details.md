# 36 · Sample player latency and report client brand and version

## Purpose

Sample optional player latency, report client brand and version, and show them on Players. This is a later-phase step.

## Prerequisites

Merge [33](33-release-rehearsal.md) and [35](35-player-distributions.md) first; 35 edits the Players page first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Player-labelled gauges, adding IPs to heartbeats, world tracking, inventing a proxy ping and per-player version lists.

## Context

Only backend player.heartbeat reports player observations. Country is captured on the first network.join via actor_first_touch. Joining all events to raw join properties would misclassify returning players.

## Tasks

1. Declare optional nonnegative bounded ping_ms in R/projecttypes/minecraft/pack.json and R/projecttypes/minecraft/presets/minecraft.json for player.heartbeat. Add plugins/minecraft/paper/src/main/resources/config.yml collectors.ping.enabled false with comment “Include each player’s ping in presence updates.”. Add L/PingCollector.java to sample [Player.getPing()](https://jd.papermc.io/paper/1.21.11/org/bukkit/entity/Player.html) on owning schedulers at heartbeat cadence, omit missing or invalid readings and clear snapshots at quit. Apply the new bound to pre-existing projects through the validated preset revision workflow.

2. Extend J/lifecycle/{ActorLifecycle,LifecycleOptions}.java with a generic bounded immutable additional-properties supplier on normal heartbeat reports. Keep generated timing fields protected. No extra event on sampling. Update clients/java/README.md and F/components/getting-started.tsx along with the release version and clients/java/build.gradle.kts. Release Java 0.3.1 for this change and bump plugins/minecraft/common/build.gradle.kts to 0.3.1 with it. The TypeScript client stays 0.3.0.

3. Create Q/compiler/ActorSampleSql.java for an API-only structured actor sample request in Q/dto/{QueryRequest,QueryResponse}.java. Allow declared numeric event samples and p50/p95 with count, grouped by an approved acquisition dimension. Join ActorAcquisitionSql on typed IDs within ClickHouse, constrain project, server and time, retain Unknown country and label sample weighting. Reject unsupported dashboard shapes.

4. Extend F/lib/queries/players.ts and F/components/games/minecraft/player-geography.tsx on the Players route with ping_ms by country, sample counts, loading, disabled, pending and insufficient-sample states. Add T/analytics/query/controller/ActorSampleTests.java and plugins/minecraft/paper/src/test/java/cc/fascinated/prism/minecraft/paper/PingCollectorTest.java.

5. Client brand and version come from the entry owner only (rules: Reporters). Velocity adds client_version from Player.getProtocolVersion() (release name) to network.join and sends client_brand in a trait snapshot on PlayerClientBrandEvent. Direct Paper adds client_version from NetworkClient.getProtocolVersion() mapped through a bounded table in new C/ClientVersions.java (unknown numbers send "protocol <n>") and client_brand from Player.getClientBrandName() once known. Normalize brand to a bounded lowercase token (64 characters). Paper behind a proxy sends neither. Declare both properties in R/projecttypes/minecraft/pack.json and the preset through the revision workflow.

6. Players adds Client versions and Client brands tables, network scope narrowed by the server filter: distinct players by their latest value in range via the structured events query (network.join grouped by client_version; actor_traits grouped by client_brand), with filter chips and counts. Where no entry owner reports them (Paper behind a proxy without the Prism proxy plugin) the tables show unavailable with the plugin that provides them. Add plugins/minecraft/common/src/test/java/cc/fascinated/prism/minecraft/ClientVersionsTest.java and extend F/lib/queries/players.test.ts.

7. Apply the API workflow (rules: API changes).

8. Run mcp-sync (rules: MCP changes).

## Acceptance checks

Compare two countries plus Unknown, invalid latency, disabled sampling, scheduler retirement and other-project IDs. Velocity-only and direct Paper each report one client_version per entry and one brand; forwarded Paper reports none; the tables count each player once. Verify no IP, no extra heartbeat and no added series labels.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-36-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-36-mcp.log" 2>&1)
(cd clients/java && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-36-client.log" 2>&1)
(cd plugins/minecraft && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-36-plugin.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'ping_ms|PingCollector' plugins/minecraft backend/src/main
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-36-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-36-build.log"
```

## Hand-off

Ping is optional backend evidence grouped by first country, with a generic numeric sample request. Client brand and version are entry-owner facts shown on Players.
