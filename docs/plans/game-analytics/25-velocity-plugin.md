# 25 · Velocity plugin: network sessions, visits and Bedrock

## Purpose

Report network entries, switches, presence and proxy gauges. Identify online Bedrock connections using the installed bridge.

## Prerequisites

Merge [23](23-plugin-common.md), [24](24-paper-plugin.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Backend player.* observations, AFK inference, BungeeCord, raw handshake payloads, a second entry on transfers and a transfer-marker profile property.

Hashing XUIDs, resolving identities from names, merging accounts, replacing IDs after mode changes and sending XUIDs.

## Context

[Velocity InboundConnection](https://jd.papermc.io/velocity/3.4.0/com/velocitypowered/api/proxy/InboundConnection.html) provides optional getVirtualHost(). [PostLoginEvent](https://jd.papermc.io/velocity/3.4.0/com/velocitypowered/api/event/connection/PostLoginEvent.html) provides the player. [ServerPostConnectEvent](https://jd.papermc.io/velocity/3.4.0/com/velocitypowered/api/event/player/ServerPostConnectEvent.html) has a nullable previous server.

Use these Velocity settings in config.yml. The generator inserts the random ID before writing even when the required name or key is still empty. Never ship a literal placeholder. Preserve comments on first write and when regenerating a removed ID.

```yaml
prism:
  # Enter your Prism API address, for example https://prism.fascinated.cc/api.
  url: "https://prism.fascinated.cc/api"
  # Enter a secret key for your project. Keep it private.
  api-key: ""

server:
  # Choose a name to show in Prism. You can rename this server at any time.
  name: ""
  # Leave this ID alone. Do not copy it to another server. Delete this line to get a new ID.
  id: "<generated on first start>"

geo:
  # Estimate each player's country on entry. Set to false to turn this off.
  enabled: true

sessions:
  # Count a reconnect within 0s to 5m as the same session. Time offline is excluded.
  rejoin-grace: 1m

collectors:
  online:
    # Report how many players are connected to this proxy.
    enabled: true
    # Report the player count every 5s to 5m.
    interval: 10s
```

[Floodgate UUIDs and prefixes](https://geysermc.org/wiki/floodgate/faq/) describe unlinked XUID-derived UUIDs. [Linked accounts](https://geysermc.org/wiki/floodgate/linking/) may use a Java identity. [Offline mode](https://geysermc.org/wiki/floodgate/issues/) can disagree with global linking. [Geyser alone](https://geysermc.org/wiki/geyser/setup/) can authenticate a Java account. Stability is limited to what the server presents.

## Tasks

1. Create V/{PrismVelocity,NetworkListener,VelocityCommands,ProxyOnlineCollector}.java. Provide the Velocity plugin annotation, initialize shared C/PluginRuntime.java at proxy startup, permission-gate commands and suggestions, route notices on admin login, cancel tasks and close asynchronously at shutdown.

2. Complete plugins/minecraft/velocity/src/main/resources/config.yml with prism.url, prism.api-key, generated UUIDv7 server.id and required server.name, geo.enabled true, sessions.rejoin-grace 1m (0–5m) and collectors.online enabled at 10s. Use only short user-facing comments that describe each setting and its range.

3. On successful PostLoginEvent capture the runtime UUID, exact username, getVirtualHost().map(address → address.getHostString()) and only when geo is enabled the player’s numeric peer address as transient client_ip. Normalize host without DNS and omit unavailable or malformed values. On the first ServerPostConnectEvent with a null previous server, use C/EntryReporter.java through ActorLifecycle to enqueue exactly one network.join with layer proxy, to_server set to the backend name and rejoin_grace_ms frozen. A login that never reaches a backend sends nothing. No raw host, forwarding data, address properties or repeated join on reload.

4. Emit network.heartbeat via the presence-only lifecycle using the shared 30-second interval. Send network.switch on ServerPostConnectEvent with a previous server (bounded from_server and to_server backend names), and network.quit once on DisconnectEvent for connections that sent network.join, with from_server and a bounded reason (disconnected, kicked, proxy_shutdown, conflicting_login). These events alone give exact network sessions and per-server visits; nothing on a switch starts a session.

5. Send a prism:link plugin message (proxy server ID, backend name) to the backend on each ServerPostConnectEvent so a Paper server can link itself (steps 16 and 24). Cancel PluginMessageEvent on prism:link when the source is a player so clients cannot forge a link. Use minecraft.proxy_online with locked server from tracked accepted connections. No backend gauges or active windows. Add plugins/minecraft/velocity/src/test/java/cc/fascinated/prism/minecraft/velocity/NetworkListenerTest.java.

6. Create C/PlatformDetector.java and thin L/BedrockDetector.java and V/BedrockDetector.java adapters. Add compile-only optional dependencies in plugins/minecraft/{paper,velocity}/build.gradle.kts, soft dependencies in plugins/minecraft/paper/src/main/resources/plugin.yml and optional plugin dependencies in V/PrismVelocity.java. Isolate classes so neither bridge is required on a Java-only installation.

7. At accepted entry only, bind the installed authentication mode. Use [FloodgateApi.isFloodgatePlayer(UUID)](https://geysermc.org/wiki/floodgate/api/) for Floodgate-managed authentication, [GeyserApi.isBedrockPlayer(UUID)](https://geysermc.org/wiki/geyser/api/) for local Geyser without Floodgate. Determine the integration once from deployment mode. No negative-result chaining or heuristic. Java-only installations report java. Omit unavailable detection for a remote bridge and disclose coverage.

8. Keep minecraft actor_id equal to the exact runtime UUID on both adapters. Preserve prefixes and case in player_name. Offline-derived UUIDs may change with name or authentication. Never cross-link. Only the entry owner sends platform java or bedrock on network.join. Forwarded backends never classify. Update plugins/minecraft/README.md and R/mcp/guide/instrumenting.md with forwarding and installation requirements.

9. Add plugins/minecraft/common/src/test/java/cc/fascinated/prism/minecraft/PlatformDetectorTest.java and extend adapter tests using fixture providers for linked, unlinked, Java-authenticated Geyser, no bridge and unavailable remote detection.

10. Run mcp-sync (rules: MCP changes).

## Acceptance checks

Velocity alone (no Paper plugin): join on lobby, switch to survival, quit gives one network.join (to_server lobby), one network.switch and one network.quit (from_server survival); a reconnect within the rejoin grace keeps one session; a proxy restart without quits leaves sessions for the builder to close at the last heartbeat. Pages show TPS, MSPT, heap, chunks, entities, mobs, world size, active playtime, deaths and client brand as unavailable. With forwarded Paper, one login and two backend connections produce one network.join, one switch, two player.join, one network.quit and one acquisition observation. Verify failed logins, missing virtual host and no geo field when disabled.

Named tests: `cc.fascinated.prism.minecraft.velocity.NetworkListenerTest` (sessions, switches, quits and prism:link cancellation) and `cc.fascinated.prism.minecraft.PlatformDetectorTest` in common (linked, unlinked, Java-authenticated Geyser, no bridge, unavailable remote detection).

Two different runtime UUIDs with similar names stay distinct. A shared runtime UUID remains one actor without an alias. Check forwarded UUID parity, prefixed name preservation and Players grouping.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd plugins/minecraft && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-25-plugin.log" 2>&1)
(cd plugins/minecraft && flock "$TMPDIR/gradle.lock" ./gradlew :velocity:test --tests 'cc.fascinated.prism.minecraft.velocity.NetworkListenerTest' > "$TMPDIR/gradle-25-velocity.log" 2>&1)
rg -n 'getVirtualHost|network.switch|proxy_online' plugins/minecraft/velocity
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-25-mcp.log" 2>&1)
rg -n 'isBedrockPlayer|isFloodgatePlayer' plugins/minecraft
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-25-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-25-build.log"
```

## Hand-off

Velocity is the sole reporter of network sessions, switches, proxy-derived visits, proxy online and proxied entry dimensions, and sends the server link to backends.

platform is a bounded firstActivity property and declared split dimension. It never forms part of the identity key.
