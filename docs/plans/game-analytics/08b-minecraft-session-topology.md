# 08b · Minecraft session topology

## Purpose

Implement the Minecraft topology that joins proxy and backend streams into network sessions and per-server visits. The pack selects it by its declared topology id. The generic replay and default topology are step 08.

## Prerequisites

Merge [07d](07d-minecraft-server-package.md) and [08](08-session-replay.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

Changes to the generic replay (08 tasks 1–4), SessionDiff, SessionReader, publication, the generic default topology, the proxy and backend reporters, and any per-actor Postgres rows.

## Context

Step 08 defines `SessionTopology`: its input is the per-stream replay results of one actor, the pack rules and the project; its output is `List<SessionInterval>`. This step implements it in `A/game/minecraft/session`. It resolves partition names only through `PartitionResolver` (07d), so the generic core never sees a server row. The Minecraft pack declares `"sessionTopology": "minecraft"` in `R/projecttypes/minecraft/pack.json`; generic packs declare `"default"`.

```bash
set -e
test -z "$(find backend/src/main/java -path '*/A/game/minecraft/session' -print 2>/dev/null)"
```

## Tasks

1. Create `A/game/minecraft/session/MinecraftSessionTopology.java`, implementing `SessionTopology`. `network` stream: `network.join` (initial server), `network.switch` (from_server, to_server) and `network.quit` (last server, reason) form one network session per connection, with switches never splitting it; emit it at actor scope. Split the same session into proxy-derived visits at each switch and emit them at partition scope keyed by the proxy's backend name. Proxy heartbeats extend presence only, never backend activity.

2. `backend` stream in the same class: `player.join`/`player.quit` visits at partition scope keyed by the server ID. Apply precedence per visit: a backend visit is also emitted at actor scope only when it intersects no proxy session of the actor; a proxy-derived visit is emitted only when it intersects no backend visit of the actor on the server it resolves to. Resolve proxy backend names with `PartitionResolver.resolvePartition(projectId, backendName)` (07d). A name that resolves to no server, or to more than one, stays unattributed: its visits keep the backend name as partition key and no registered server. Actor-scope rows of one actor never count the same millisecond twice (a later start excludes covered time; ties by server ID). Clip backend active ranges into covering proxy sessions. Emit only actor scope for unpartitioned kinds. Record the stream in context JSON.

3. Register the implementation under the id `minecraft` in the topology registry from step 08 task 6. Add `"sessionTopology": "minecraft"` to `R/projecttypes/minecraft/pack.json` through the validated pack workflow (03).

4. Create `T/analytics/game/minecraft/session/MinecraftSessionTopologyTests.java`. Seed registered servers through `MinecraftServerRepository` (07d). Cover the topology cases listed in Acceptance.

## Acceptance checks

Named test: `cc.fascinated.prism.analytics.game.minecraft.session.MinecraftSessionTopologyTests`. Each case asserts network sessions, per-server visits and distinct players:
- Proxy only: join, switch and back, quit = one network session and three visits; a rejoin inside grace is one session, beyond it two.
- Backend only: lobby to survival is two visits and two network sessions; overlapping visits count each millisecond once.
- Both: proxy authoritative at network scope; equal timestamps resolve to the authoritative source.
- Proxy added or removed mid-history.
- Proxy crash or orphan: closes at the next join or 150 s after the last event.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
rg -n 'MinecraftSessionTopology|PartitionResolver' backend/src/main/java
! rg -q 'minecraft|Minecraft' backend/src/main/java/cc/fascinated/prism/analytics/actor
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.game.minecraft.session.*' > "$TMPDIR/gradle-08b-test.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-08b-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-08b-build.log"
```

## Hand-off

Step 10 publishes whichever topology the pack declares: `default` for generic packs, `minecraft` for Minecraft. Presence queries (26) read the published rows and need no topology code.
