# 23 · Minecraft plugin modules and shared core

## Purpose

Create a composite multi-platform Minecraft build. Share validated configuration, commands, status and notices.

## Prerequisites

Merge [21](21-java-lifecycle.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

Spigot support, BungeeCord implementation, simulator reuse, duplicating Java client code or publishing.

Server-specific scheduling, a second retry policy, exposing request details or configuration options for identity or names.

## Context

clients/java/settings.gradle.kts names prism-client. Reusable delivery, lifecycle, metrics and health already live there. Target Java 25, Paper/Folia 1.21.11 and Velocity 3.4 API. Plugin version 0.1.0.

J/delivery/DeliveryMonitor.java owns health, J/PrismClient.java owns delivery and J/collector/CollectorScheduler.java owns scheduling. server.id is a unique project-wide ID across proxy and backend installations.

Both packaged files start with these settings. The generator inserts the random ID before writing even when the required name or key is still empty. Never ship a literal placeholder. Preserve comments on first write and when regenerating a removed ID.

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
```

## Tasks

1. Create the one Gradle root project in plugins/minecraft: settings.gradle.kts (includes common, paper and velocity and `includeBuild("../java")`, with the PaperMC and Gradle plugin repositories), gradle/libs.versions.toml (every dependency and plugin version, including Paper 1.21.11, Velocity 3.4 and Shadow), and a convention plugin in buildSrc/ (`prism.minecraft-conventions`) that pins the Java 25 toolchain, UTF-8 and the shadow setup: relocation of private dependencies, service-descriptor merging and server-API exclusion. Create plugins/minecraft/gradle/wrapper/{gradle-wrapper.jar,gradle-wrapper.properties}, plugins/minecraft/gradlew and plugins/minecraft/gradlew.bat using the repository wrapper version. Add no root build.gradle.kts unless the convention needs one. Formatting follows the repository .editorconfig. Generate dependency locks for the root build.

2. Create plugins/minecraft/{common,paper,velocity}/build.gradle.kts, each applying the convention plugin and declaring only its own dependencies; no module repeats toolchain, repository or shadow config. common depends on cc.fascinated.prism:prism-client:0.3.0 and has no server dependencies. paper compiles against Paper only plus an isolated Folia source set and runtime-specific entry point. velocity uses compile-only velocity-api and its annotation processor. paper and velocity each produce one shadow jar that includes common. `./gradlew build` from plugins/minecraft builds both jars.

3. Add plugins/minecraft/README.md module boundaries and plugins/minecraft/common/src/test/java/cc/fascinated/prism/minecraft/IsolationTest.java checking platform-free common and Java packages. Generate dependency lockfiles using the command below.

4. Create C/{PluginRuntime,PluginConfig,PrismCommand,StatusRenderer,AdminNotifier,EntryReporter}.java. Read defaults from each jar’s config.yml on first start. Validate unknown options, absolute HTTP(S) prism.url ending in API base without userinfo, query or fragment, strip trailing slash, require prism.api-key and server.name (1–64 printable characters). On first start or absent server.id, generate a random UUIDv7 using J/ServerIdentity.java and persist atomically before enabling delivery. Reject malformed existing IDs or failed writes. Name edits preserve history. Lock server to that UUID in all event properties, metric labels and lifecycle partitions. Use PrismClient.registerServer on enable, reload, rename and a 5-minute timer. On rejection suspend exports and show the current fault. Keep the registration timer running on recoverable faults so a corrected registration can resume exports. An ID is unique per installation in the project, including proxies.

5. Create plugins/minecraft/paper/src/main/resources/config.yml and plugins/minecraft/velocity/src/main/resources/config.yml with prism.url set to https://prism.fascinated.cc/api and blank prism.api-key and server.name. Generate server.id on first write. Comment “Leave this ID alone. Do not copy it to another server. Delete this line to get a new ID.” Comment for server.name “Choose a name to show in Prism. You can rename this server at any time.” Comment only what owners set, ranges and effect. Both put enabled: true under geo with comment “Estimate each player’s country on entry. Set to false to turn this off.” No other geo field. Paper reports direct entries according to its proxy forwarding settings. Velocity always owns proxy entries. In plugins/minecraft/README.md give one example with a unique proxy and two independent backend installations in one project. Do not include a reusable ID in example config.

6. Implement /prism status and info as synonyms and reload for console or prism.admin. Check execution and suggestions. Render version, API v1, server, current state, last success/error or Never, event and metric delivery counts, queued/in-flight/dropped, tracked players and per-collector last reading. Show Waiting for first send until proven healthy. Show server.name, software and registration status. Warn admins about missing name, invalid generated ID, failed persistence or archived registration. Explain the cloned-config risk in plugins/minecraft/README.md.

7. Keep commands and admin notices active with sending disabled. On each admin join show a single actionable current fault. Missing URL/key/name or invalid ID names the field and /prism reload. Unauthorized recommends checking the secret key. Unreachable names the URL and connection. Distinguish invalid URL, archived project, setup and temporary outage. Warn console on transition, startup/reload setup failure and at most every 5 min for unchanged faults. Clear notices on recovery. Adapters can add one setup notice (step 24 uses it for a missing proxy reporter) through the same AdminNotifier and StatusRenderer path.

8. Validate reload off tick, swap atomically via adapter and reply on sender scheduler. Invalid settings quiesce. Same destination preserves counters, connections and idle clocks, closes old windows and applies grace next join. New target/key/server isolates old queue, accounts for abandoned items and starts fresh tracking. Never resend an entry for an existing connection. Close asynchronously with a deadline.

9. EntryReporter emits network.join once per accepted edge connection with locked server, layer, player_name, frozen rejoin_grace_ms, to_server when a proxy reports it, and optional normalized host, platform and transient client_ip (only when geo.enabled). Never log raw addresses, names or secrets. Add plugins/minecraft/common/src/test/java/cc/fascinated/prism/minecraft/PluginRuntimeTest.java.

## Acceptance checks

Build from a clean checkout with the composite dependency, verify dependency graphs and that a missing platform cannot load the other’s classes.

Test first start with the default URL and missing key and name, malformed duration/URL, disabled mode, reload races, old key isolation, no duplicate listeners, denied suggestions, historical fault after recovery and admin-only messages. Test missing-line regeneration, invalid present ID, cloned configuration, rename with uninterrupted history and registration retries.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd clients/java && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-23-client.log" 2>&1)
(cd plugins/minecraft && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-23-plugin.log" 2>&1)
rg -n 'includeBuild|shadowJar|velocity-api' plugins/minecraft -g '*.kts'
(cd plugins/minecraft && flock "$TMPDIR/gradle.lock" ./gradlew build --write-locks > "$TMPDIR/gradle-23-locks.log" 2>&1)
rg -n 'prism.fascinated.cc/api|geo:|prism.admin' plugins/minecraft
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-23-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-23-build.log"
```

## Hand-off

plugins/minecraft/common contains only Minecraft-shared code. plugins/minecraft/paper produces one Paper/Folia jar, plugins/minecraft/velocity another. Thin adapters own server calls.

Adapters provide scheduler and sender callbacks. Shared EntryReporter is the sole builder of network.join. Geo is on by default.
