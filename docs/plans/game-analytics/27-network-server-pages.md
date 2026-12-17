# 27 · Network page and server detail

## Purpose

Make Network the Minecraft project landing page. Compare network presence and inspect one registered server.

## Prerequisites

Merge [18](18-curated-pages.md), [24](24-paper-plugin.md), [25](25-velocity-plugin.md), [26](26-presence-queries.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

A new dashboard, dashboard schema changes, summing or averaging server gauges, adding daily uniques and direct database access.

Dashboard documents, game-specific APIs, interpolated SQL, inferred global Folia readings and summing gauges.

## Context

F/routes/_app/$orgSlug/$projectSlug/index.tsx currently prefetches overviewDashboardQuery and renders StaticDashboardViewer. The Minecraft landing view is a dedicated page. gameAnalyticsQuery(projectId,request) posts API-only presence measures using one actor snapshot per response.

A/game/minecraft/server/controller/MinecraftServerController.java lists project servers by immutable UUIDv7 with name, software, versions, first_seen, last_seen and archive state. Use name for display and UUID for filters. Machine registration refreshes every five minutes.

## Tasks

1. Register network first in R/projecttypes/minecraft/pack.json, the only page registry, and its component in F/components/games/minecraft/index.ts. Update F/components/app-sidebar.tsx to place Network first for Minecraft. In F/routes/_app/$orgSlug/$projectSlug/index.tsx render the handmade Network page and prefetch its data for this pack. Keep generic overview unchanged. Preserve ordinary Overview access for Minecraft via new F/routes/_app/$orgSlug/$projectSlug/overview.tsx sharing the existing overview component extracted into F/components/project-overview.tsx.

2. Create F/lib/queries/network.ts and F/components/games/minecraft/{network-page,network-stats,online-histogram,network-rankings,network-servers}.tsx with GamePageToolbar and titles only. Cards and scope: Players (all time), New players (last 7 days), Online now, Online chart with summary table and Compare, and Acquisition are network scope, narrowed by the URL server filter; the Servers table (online now, peak, TPS, MSPT per server, with a Lowest TPS stat) is per-server and its row click sets the server filter. Fixed-window cards carry the window in the title.

3. Request presence.measure retained_reach once. Display total distinct actors from history_from through H with actual dates. Request first_observed_count for [H−7d,H) and [H−14d,H−7d), using that same H. Show absolute delta and percent only for nonzero previous count. Incomplete old windows show comparison unavailable. Mark recent results provisional. Pin H and the active revision using presence_series first. Submit other requests with that as_of, discard the group and refresh on a revision conflict.

4. Request presence_series for the selected range and bucket interval. Display current distinct connected actors immediately before H as Online now; RefreshControl's auto-refresh keeps it current. After 150 s receipt lag show a stale warning with the last measured value instead of the live number. Render CCU histogram bars with PCU peak marker, the exact earliest peak timestamp via formatDateTime and a peak-in-range stat. Suppress uncovered buckets and flag incomplete range.

5. Request acquisition_breakdown individually for platform (Java, Bedrock, Unknown), country and join_host. Show ranked counts and share bars against the full scoped retained population with Other and Unattributed, never a re-normalized top N. Join bounded domain metadata for display only.

6. When the range's sessions come only from backend data and more than one server reported, show one plain notice above the sessions figures: “Sessions are counted per server visit. Install the Prism Velocity plugin to count network sessions.” Hide it once proxy sessions exist in the range.

7. Create F/lib/queries/network.test.ts and F/lib/network-stats.test.ts for new F/lib/network-stats.ts. Cover skeletons, per-section retry, preset activation, empty installs, known zero, stale or immature coverage, equal peaks, changed server, keyboard and mobile layouts, and route selection across project switches.

8. Add F/routes/_app/$orgSlug/$projectSlug/servers/$serverId.tsx under the Servers sidebar. Validate route UUID, guardPackPage and project VIEW. Link from F/components/games/minecraft/servers-page.tsx and add F/components/games/minecraft/{server-detail,server-health,server-worlds,server-sessions}.tsx. Load name, software, versions, first/last seen and archived status from F/lib/queries/servers.ts. Show absent, archived or stale registration distinctly.

9. Extend F/lib/queries/server-analytics.ts with actors minecraft presence.measure presence_series for whole network and selected server partition. Compare the deduplicated network sparkline and current CCU against each server using the same source and timestamp. Add the list’s online sparkline and current stat from these readings in this merge. Never sum proxy and backend gauges. Keep gauge diagnostics separate. Show TPS per backend, no network TPS. Bound visible rows and query concurrency.

10. Use F/components/games/minecraft/online-histogram.tsx for per-server CCU bars, peak PCU and exact peak_at timestamp. Show stale current data after 150 s lag. Query acquisition_breakdown for platform and country scoped to actors active in the selected range on the selected UUID. Display original project acquisition, no reinterpretation as a server-local country.

11. Query metrics latest/avg/max with server eq UUID for minecraft.online, tps, mspt, region_tps_min, heap_used_bytes, loaded_chunks and entities using minecraft. prefix throughout. Group world_chunks, world_entities and world_size_bytes by world and mobs by type. Use proxy_online on Velocity. Panels the installed plugins cannot provide (TPS, MSPT, heap, chunks, entities, mobs, world size, deaths and active time for a backend without the Paper plugin) show as unavailable with the plugin that provides them.

12. Query events count player.join, player.quit by reason and player.death by world and death_cause. Query actors sessions, sessions_per_actor, avg_session_ms, median_session_ms, connected_ms and active_ms at server scope: these are the server's visits, from its backend plugin or, without one, from proxy switches. Active time is unavailable for proxy-derived visits. Scope every query by server UUID; server detail is per-server throughout.

13. Extend F/lib/queries/server-analytics.test.ts for stale, loading, retry, empty, unsupported, immature and permission states, archived entries, server switch, distinct IDs after rename, transfers and cross-project rejection.

14. Reserve the bottom of F/components/games/minecraft/server-detail.tsx for the separately authorized deletion workflow. Keep archive and deletion distinct.

## Acceptance checks

A player present at proxy and on two backends counts once at network scope and once on each server. Validate direct, proxy-only, mixed and forwarded-only operation, a peak between bucket starts, historical chart versus current stat and retained versus selected ranges. Generic navigation is unchanged.

Verify platform totals and PCU ties, name changes and no duplicate joins. Backend-only with two servers shows the visit notice; Velocity-only shows per-server online from switches and unavailable telemetry panels.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd frontend && bun run generate-routes)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'presence_series|network-page|network-stats' frontend/src
rg -n 'minecraft.proxy_online|server-analytics' frontend/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-27-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-27-build.log"
```

## Hand-off

Network is the first Minecraft sidebar destination and project root. Servers, Players, Domains and ordinary management views remain accessible.

Server detail shares presence semantics with Network and provides a private server-specific view without new dashboard fields.
