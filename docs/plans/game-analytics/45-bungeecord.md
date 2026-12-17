# 45 · Add a later BungeeCord adapter under the same ownership rules

## Purpose

Add a later BungeeCord adapter under the same ownership rules. This is a later-phase step.

## Prerequisites

Merge [33](33-release-rehearsal.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Adding this to the first release, Spigot, a second vote integration, derived IDs and alternate event names.

## Context

plugins/minecraft/common provides EntryReporter, PluginConfig, PrismCommand, StatusRenderer and AdminNotifier. The proxy owns network.join, network.heartbeat, network.quit, network.switch and minecraft.proxy_online. Forwarded Paper has entry reporting disabled. One reporter per connection.

## Tasks

1. Verify the supported BungeeCord runtime API and lock the chosen version before coding. Add plugins/minecraft/bungeecord/build.gradle.kts applying the convention plugin, include it in the root plugins/minecraft/settings.gradle.kts, create plugins/minecraft/bungeecord/src/main/resources/{bungee.yml,config.yml} and plugins/minecraft/bungeecord/src/main/java/cc/fascinated/prism/minecraft/bungee/PrismBungee.java. Its shadow jar uses the existing common boundary and is produced by the root build.

2. Adapt authenticated runtime UUID, prefixed names, virtual host, switches and disconnects into EntryReporter. Use generated UUIDv7 server.id, required server.name, secret registration and geo.enabled true. Mirror the Velocity session events (network.join on first connect with to_server, network.switch, network.quit with from_server and reason, rejoin grace) and the prism:link message. Send the transient client_ip on entry alone. Never copy the legacy forwarded host payload. Register software in R/projecttypes/minecraft/pack.json and update plugins/minecraft/README.md.

3. Extend plugins/minecraft/scripts/smoke.sh and .github/workflows/minecraft.yml with one BungeeCord and two forwarded Paper backends. Verify exactly one entry and two backend joins. Check tombstone, reload, registration, missing bridge and no raw address in logs.

4. Run mcp-sync (rules: MCP changes).

## Acceptance checks

Existing Velocity and Paper/Folia jars still load independently. Confirm the adapter sends identical owned facts with the correct platform context.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-45-mcp.log" 2>&1)
(cd plugins/minecraft && flock "$TMPDIR/gradle.lock" ./gradlew clean build > "$TMPDIR/gradle-45-plugin.log" 2>&1)
rg -n 'PrismBungee|bungeecord' plugins/minecraft
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-45-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-45-build.log"
```

## Hand-off

BungeeCord is a later independently packaged proxy adapter.
