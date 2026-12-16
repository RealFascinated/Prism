# 38 · Actor profile and leaderboards

## Purpose

Add a private actor profile drill-down. Rank players by observed connected and active playtime. This is a later-phase step.

## Prerequisites

Merge [33](33-release-rehearsal.md) and [37](37-country-map.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

Raw SQL, actor linking, public profiles, personal erasure and automatic annotations.

Public links, lifetime rankings beyond retained history, per-player metric series and offline name lookups.

## Context

A/actor/controller/ActorProfileController.java exposes retained as-of traits. The existing query endpoint accepts actor_id only with actor_kind. Player names and client brand are untrusted mutable text.

Players and its private profile route already exist. Structured actor metrics tables accept actor_id grouping and ordering. Published ranges exclude reconnect gaps.

## Tasks

1. Create F/routes/_app/$orgSlug/$projectSlug/players/$actorId.tsx as a child destination of the Players sidebar entry. Guard pack access and VIEW. Move F/routes/_app/$orgSlug/$projectSlug/players.tsx to F/routes/_app/$orgSlug/$projectSlug/players/index.tsx and update its file route ID so the child renders independently. Use encoded ID, fixed minecraft kind and project-keyed F/lib/queries/actor-profile.ts with the selected as-of bound.

2. Create F/components/games/minecraft/actor-profile.tsx and F/lib/queries/profile-activity.ts. Query actor_id-filtered first_seen/last_seen, sessions, connected_ms and active_ms by backend stream plus event counts over time for player.join, player.quit and player.death. Show the latest complete snapshot at the selected instant and treat unknown traits independently of missing observations.

3. Link from F/components/games/minecraft/players-page.tsx. Add F/lib/queries/profile-activity.test.ts covering encoded IDs, scoped requests, inaccessible projects, loading, retries, empty, archived and incomplete history. Escape all values and exclude identifiers from analytics logs.

4. Add F/lib/queries/playtime-ranking.ts using gameAnalyticsQuery for source actors, actor_kind minecraft, stream backend, group_by actor_id, metrics connected_ms and active_ms without interval. Order descending by selected measure and apply bounded limit, optional server equality and UTC day/week/range.

5. Create F/components/games/minecraft/playtime-ranking.tsx in F/components/games/minecraft/players-page.tsx under Players. Show durations, selected window, clipped history, lag and truncation with profile links. Render loading, empty, pending, retry and unsupported network-only states.

6. Create F/lib/queries/playtime-ranking.test.ts covering order, bounds, server partition, multiple projects and no per-row profile fanout.

## Acceptance checks

Verify one UUID across two projects and a typed web identity cannot leak, as-of changes replace the whole snapshot, and missing traits leave activity visible.

Verify overlapping servers count once at actor scope, ties are stable, dropped windows are visible and GET access remains private.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd frontend && bun run generate-routes)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'profile-activity|actor-profile' frontend/src
rg -n 'playtime-ranking|connected_ms' frontend/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-38-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-38-build.log"
```

## Hand-off

The private profile route is available for leaderboard and manual metadata links.

Playtime ranking reuses existing actor tables with no new result type.
