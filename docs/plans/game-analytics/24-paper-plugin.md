# 24 · Paper plugin: player events and server telemetry

## Purpose

Collect Paper and Folia lifecycle and direct entries. Sample bounded backend telemetry safely on both runtimes.

## Prerequisites

Merge [23](23-plugin-common.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

Proxy session events, reporting the proxy IP, detecting Bedrock by a name prefix or touching remote regions synchronously.

Global Folia MSPT, per-player metric series, synchronous directory walks and cross-region blocking.

## Context

[Paper Player](https://jd.papermc.io/paper/1.21.11/org/bukkit/entity/Player.html) inherits nullable [NetworkClient.getVirtualHost](https://jd.papermc.io/paper/1.21.11/com/destroystokyo/paper/network/NetworkClient.html). [Velocity forwarding](https://docs.papermc.io/velocity/player-information-forwarding/) uses proxies.velocity.enabled or legacy settings.bungeecord. [Velocity’s handshake](https://github.com/PaperMC/Velocity/blob/dev/3.0.0/proxy/src/main/java/com/velocitypowered/proxy/connection/backend/VelocityServerConnection.java) can pass the client host. [BungeeCord](https://github.com/SpigotMC/BungeeCord/blob/master/proxy/src/main/java/net/md_5/bungee/ServerConnector.java) can append forwarding data. Presence of a host proves nothing about ownership.

Use these Paper/Folia settings in config.yml. The generator inserts the random ID before writing even when the required name or key is still empty. Never ship a literal placeholder. Preserve comments on first write and when regenerating a removed ID.

```yaml
prism:
  # Enter your Prism API address, for example https://analytics.example.com/api.
  url: ""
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
# Use auto to check for a proxy. Choose "off" behind a proxy or "on" only for direct connections.
entry-reporting: "auto"
sessions:
  # Stop counting active time after 10s to 30m without movement.
  afk-timeout: 1m
  # Count controls and interactions while standing still.
  count-input: false
  # Count a reconnect to this server within 0s to 5m as the same visit. Time offline is excluded.
  rejoin-grace: 1m
  # Report presence every 10s to 30s.
  heartbeat: 30s
```

J/collector/CollectorScheduler.java handles timing, isolation and caps. [Folia getRegionTPS](https://jd.papermc.io/folia/1.21.11/org/bukkit/Server.html) may return null and index 2 is one minute. Server gauges are distinct from minecraft.proxy_online.

Append to the Paper/Folia config.yml without replacing the installation ID or operator choices.

```yaml
# Turn off a reading to stop sending it. Choose intervals from 5s to 5m unless noted.
collectors:
  # Players on this server.
  online:
    enabled: true
    interval: 10s
  # Server tick performance or sampled regional tick performance on Folia.
  ticks:
    enabled: true
    interval: 15s
  # Memory used by the server.
  memory:
    enabled: true
    interval: 15s
  # Loaded chunks and entities in each world.
  worlds:
    enabled: true
    interval: 30s
  # Loaded mobs by type.
  mobs:
    enabled: true
    interval: 30s
    # Show 1 to 256 types. The rest appear as Other.
    max-types: 64
  # World size on disk. Choose 5m to 60m.
  world-size:
    enabled: true
    interval: 30m
```

## Tasks

1. Create plugins/minecraft/paper/src/main/resources/plugin.yml with Prism, STARTUP, api-version '1.21.11', folia-supported true, command prism and prism.admin default op. Add L/{PrismPlugin,ServerTasks,PlayerListener,ActivityListener,EntryOwnership}.java. Register shared command, notices and reload once. Follow [Folia scheduling](https://docs.papermc.io/paper/dev/folia-support/) for global lifecycle, per-entity capture, regional work and cancellation.

2. Implement one auto detector. [Server.Spigot config accessors](https://jd.papermc.io/paper/1.21.11/org/bukkit/Server.Spigot.html) are deprecated and [Paper’s legacy object](https://github.com/PaperMC/Paper/blob/ver/1.21.11/paper-server/src/main/java/io/papermc/paper/configuration/PaperConfigurations.java) loads files and traverses worlds. Read only config/paper-global.yml proxies.velocity.enabled and spigot.yml settings.bungeecord via bounded off-tick YAML parsing; re-verify both keys against the Paper 1.21.11 configuration docs in this step. Never output config contents. Either true disables entry. Missing or unreadable settings leave auto ownership unresolved and reporting disabled with guidance. on asserts a direct server only and must reject known forwarding. off disables entry, including for nonstandard proxies. Explain auto, on and off in plugins/minecraft/paper/src/main/resources/config.yml in plain terms. A direct override requires the owner to assert no proxy sends entries. Forwarding and the proxy-only option always suppress both country input and domain on Paper.

3. On accepted direct PlayerJoinEvent use getVirtualHost().getHostString() when present, validate lowercase DNS, strip final dot and omit IP literals, malformed, control or forwarding payloads. Send C/EntryReporter.java network.join with layer direct and nullable transient client_ip from the actual peer only when geo.enabled. Never send host, platform or address on player.join. Forwarded Paper sends no entry even without a proxy plugin.

4. All backends emit player.join, player.heartbeat, player.quit and player.death with layer backend, locked server, getUniqueId().toString() and exact player_name from getName(). Join includes world, server game_version and frozen rejoin_grace_ms. Emit complete traits at join. Client brand and version belong to the entry owner (step 36), never to player.join. Include quit reason kicked, timed_out, disconnected or erroneous_state and death world and damage type key.

5. Set plugins/minecraft/paper/src/main/resources/config.yml sessions.afk-timeout 1m (10s–30m), count-input false, rejoin-grace 1m (0–5m), heartbeat 30s (10–30s) with owner-only comments. Use IdleActivitySource on join and uncancelled position changes, ignore teleport and look-only. Optional controls/interactions reset idle. Drain before quit, handle retired entities and reconcile online players without inventing new entries.

6. Create L/ProxyLink.java registering the incoming plugin channel prism:link. Trust a link only when modern Velocity forwarding is on (the detector in task 2 found the proxy and the backend verifies the forwarding secret); any other link is ignored and counted, so a client or unverified backend cannot register itself to a proxy. A trusted message (proxy server ID and this server's backend name) is buffered if it arrives before PlayerJoinEvent, sent as the proxy object in the next registration (step 16), and re-registered when it changes. When the detector finds a proxy and no trusted link arrived within 10 s of the first player join since start, show in /prism status and the admin join notice: "This server is behind a proxy without the Prism Velocity plugin. Install it on the proxy to count network sessions exactly. Until then each server visit counts as a session." Name the BungeeCord plugin when settings.bungeecord is the flag. Clear the notice when a trusted link arrives.

7. Add plugins/minecraft/paper/src/test/java/cc/fascinated/prism/minecraft/paper/EntryOwnershipTest.java for both forwarding flags, overrides, unknown flags, disabled geography, a link message clearing the proxy notice and the notice after 10 s without one.

8. Create L/{TickCollector,WorldCollector,MobCollector,WorldSizeCollector,WorldListener}.java. The Folia readings live in plugins/minecraft/paper/src/folia/java/cc/fascinated/prism/minecraft/paper/FoliaTicks.java, compiled in its own source set and not shaded into a multi-release path. The Paper jar loads it only through Class.forName after Folia's scheduler class is found, so Paper never links it. Paper's getTPS() is never called on Folia. Register via L/PrismPlugin.java. Capture immutable observations on owning schedulers. Use base HeapCollector for heap_used_bytes.

9. Complete plugins/minecraft/paper/src/main/resources/config.yml collectors with enabled flags and defaults online 10s, ticks and memory 15s, worlds and mobs 30s, world-size 30m. Accept 5s–5m except size 5–60m. mobs.max-types 64, range 1–256. Comments describe readings and user choices only.

10. Publish minecraft.online from tracked players. Paper minecraft.tps from getTPS()[0] and minecraft.mspt from getAverageTickTime(). Folia minecraft.region_tps_min uses minimum successful one-minute occupied-location sample on entity schedulers. Reject stale observations, skip nulls.

11. Track loaded_chunks and entities totals and world_chunks and world_entities by world via chunk and entity add/remove events from STARTUP through unload. Use minecraft.mobs by type with deterministic allowlist prioritizing zombie, skeleton, creeper and turtle. Aggregate residual as other. Publish zero after disappearance. Limit worlds and types before registration.

12. Capture world folders safely and walk regular files asynchronously, without symlinks or nested world roots. Skip incomplete scans. Publish minecraft.world_size_bytes per world, including nether and end when present. All metric names have minecraft. prefix and locked server. Respect project series budget. Add plugins/minecraft/paper/src/test/java/cc/fascinated/prism/minecraft/paper/CollectorTest.java.

## Acceptance checks

Named tests: `cc.fascinated.prism.minecraft.paper.EntryOwnershipTest`, `cc.fascinated.prism.minecraft.paper.CollectorTest`, and `ProxyLinkTest` (new) for trusted and untrusted prism:link messages, buffering before join, and the notice timing. Test direct, modern forwarding, legacy forwarding, unknown configuration, invalid host, disabled setup and per-region transfers. Assert no file/network work on ticks and exactly one direct network.join, zero for forwarded Paper. Load-check the Folia path: the Paper jar starts on Paper with FoliaTicks absent, and on Folia with it present, with no NoClassDefFoundError.

Simulate enable, chunk churn, transfers, unload, disappearing mobs, symlinks, scan failures, series saturation and late completions. Verify no tick waits, no global Folia readings and no stale gauge repetition.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd plugins/minecraft && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-24-plugin.log" 2>&1)
(cd plugins/minecraft && flock "$TMPDIR/gradle.lock" ./gradlew :paper:test --tests 'cc.fascinated.prism.minecraft.paper.*' > "$TMPDIR/gradle-24-paper.log" 2>&1)
rg -n 'getVirtualHost|entry-reporting|afk-timeout' plugins/minecraft/paper
rg -n 'getRegionTPS|world_size_bytes|max-types' plugins/minecraft/paper
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-24-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-24-build.log"
```

## Hand-off

Paper owns player.* and server telemetry. A direct Paper server also reports network.join. Behind a proxy it never does; entry dimensions then need the Prism proxy plugin, and the plugin tells the owner so. ProxyLink feeds the server link used for per-server visit precedence.

The handmade server detail view consumes the declared gauges and bounded labels.
