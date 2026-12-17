# 29 · Verify both plugin jars and the reporting matrix

## Purpose

Verify both plugin jars and the reporting matrix.

## Prerequisites

Merge [28](28-server-deletion.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

Publishing a release during verification, platform-specific delivery code, a shared jar or Spigot.

## Context

plugins/minecraft/common owns command/config/status on the base Java client. plugins/minecraft/paper supports Paper and Folia. plugins/minecraft/velocity owns proxied network observations. A direct entry and a backend session are distinct facts.

## Tasks

1. Create plugins/minecraft/scripts/smoke.sh and plugins/minecraft/common/src/test/java/cc/fascinated/prism/minecraft/ReportingMatrixTest.java. Use pinned authorized runtime fixtures with synthetic players, disposable projects and mock failure endpoints. Verify plugins load without optional integrations and cleanly cancel after disconnect, region transfer, reload and shutdown. Verify deleting an installation returns server_deleted on the next registration and submission, disables delivery and gives the deleted-server notice without silently creating an identity.

2. Test direct Paper and Folia each send one network.join layer direct and backend player.*. Velocity only sends one network.join layer proxy with to_server, proxy network.heartbeat, switch, network.quit with from_server and reason, and the proxy gauge. Both together keep exactly one entry through two switches with three backend joins, and each Paper server links to the proxy. Forwarded Paper without a Prism proxy plugin shows the proxy notice in /prism status and on admin join. Forwarded Paper alone emits backend facts only. Test modern, legacy, explicit off and contradictory on. Only entry owner can send join_host, platform or transient client_ip.

3. Check actor count, zero duplicate joins per stream, cloned ID documentation and cross-layer registration conflict, disabled/unauthorized/unreachable admin join messages, console and player permissions, key recovery, saturation, no sensitive output and no tick-blocking calls. Verify Players, Domains and Server sections with a synthetic project.

4. Create .github/workflows/minecraft.yml on plugin, clients/java and backend/openapi.json changes. JDK 25 clean root build producing both shadow jars, isolated Paper/Folia/Velocity smoke jobs, inspect artifacts for private relocation, service descriptors and absent server classes, upload separate versioned jars. Gate release on matching minecraft-v tags only. Update plugins/minecraft/README.md and F/components/getting-started.tsx.

## Acceptance checks

Run both artifacts on all three supported runtimes. Validate against raw event counts and typed query results, with no actual player addresses: proxy only, backend only (a hop is two sessions, one player), both (proxy authoritative, backend visits per server), proxy added and removed mid-history, and a killed proxy whose sessions close at the last event seen. Verify cloned UUID risks are documented and names update without splitting sessions.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd plugins/minecraft && flock "$TMPDIR/gradle.lock" ./gradlew clean build > "$TMPDIR/gradle-29-plugin.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'shadowJar|minecraft-v' .github/workflows/minecraft.yml plugins/minecraft
bash plugins/minecraft/scripts/smoke.sh
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-29-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-29-build.log"
```

## Hand-off

Two tested plugin artifacts and a deterministic smoke script are required before release.
