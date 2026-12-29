# Game analytics plan · consolidation changelog

This file records how the plan went from 75 step files to 46. It lists the merges, the shared rules file, the owner feedback and additions that were applied, and the contradictions that were resolved. The old files are kept outside the repo at `/mnt/data/liam/claude/temp/ga-old/`.

Note: `.gitignore` was changed from `plans/` to `/plans/`, which ignores only the repository-root `plans/` directory. These files under `docs/plans/` are not ignored and show as untracked (`?? docs/plans/`).

## Contradictions found and how each was resolved

1. **Network sessions.** Steps 12/13, 44b and the mockups merged backend visits across servers with a time-gap grace. Owner decision: no merge across servers anywhere. Network sessions come only from the proxy stream (`network.join/switch/quit/heartbeat`). Backend-only setups count each server visit as a session. The algorithm, its tests and its wording were removed from 08, 10, 13, 26, 27, 29 and the mockups.
2. **Geography default.** Steps 22/23 and the plugin configs had geography as opt-in. It is now on by default: `prism.geo.enabled: true` (14), and plugin `geo.enabled: true` with "Set to false to turn this off." (23, 24, 25, 45).
3. **Server deletion.** Old 44d paused ingest, fenced the server and rebuilt sessions. New 28 is an online, resumable job:
   - tombstone first (`server_deleted`)
   - drain buffers
   - mutations on raw events and server metrics only
   - wait for `system.mutations.is_done`
   - verify that actor_sessions, actor_day, actor_first_touch and events_hourly are unchanged
   - "Deleted server (name)" labels
   - all downtime and rebuild wording removed
4. **GeoLite2 credit on pages.** Steps 29–31, 44b and the mockups showed the credit on curated pages. It now appears only in docs/deploy.md and the admin geography status (14, rules). The owner ruled this placement stands, so it is no longer an open decision.
5. **Proxy event fields.** The `network.join` "server" field meant the backend in some steps and the reporter in others. Now `server` is always the reporting plugin's ID. `to_server` and `from_server` carry backend names, resolved through `prism:link` (03, 06, 16, 25).
6. **Page refresh.** 44b had a fixed 30 s Network refresh and "updated N ago" text. Every curated page now uses `GamePageToolbar` (the dashboards' PageToolbar, TimeRangePicker and RefreshControl, with URL sync). Pages show a stale warning only when data is stale (17, 18, 27).
7. **One reporter per fact.** Old 41 sent `client_brand` on backend `player.join`, while 54 also reported it from the proxy. Now only the entry owner sends it: Velocity, or direct Paper. Forwarded Paper sends neither (24, 36).
8. **Drop-off threshold.** First-session early drop-off was under 5 minutes in 52/53. The drop-off group is 10 minutes. Both now use `<600000 ms`, and the buckets are 1/5/10/15/30/60 (34, 35).
9. **Per-server Servers page.** It showed a Network row and a "Network online" card, which mixed in a network-scope figure. Both were removed; the card is now Lowest TPS (18, servers mockup).
10. **Acquisition server filter.** Step 21 rejected partition predicates, while pages needed a server filter. The server filter now narrows the actor set, and the attributed value stays network first touch (13).
11. **Domains server filter.** Old 31 said "no server filter", which conflicts with scope rule c. Domains are network-scope, and the shared server filter narrows the player set (18).
12. **Deletion benchmark.** `server-erasure.ts` measured blocked time. It became `server-deletion.ts`, which measures job duration and surviving-server ingest latency (31, 32).
13. **Purpose sections.** These had duplicated "later-phase" sentences and multi-paragraph intros. They are now one paragraph each.
14. **Retention minimum.** A "Minimum 20" toolbar control conflicted with the fixed minimum of 20. The control was removed, and the minimum is stated in the "How this is counted" box.
15. **GeoIP source.** Steps 14, 33, 37 and the rules used a keyless, attribution-only country database. They now use MaxMind GeoLite2 Country (MMDB), which needs an admin-set account id and license key, with the credit shown only in docs/deploy.md and the admin geography status.
16. **Owner ruling on GeoIP.** GeoIP lookup runs on the backend with MaxMind GeoLite2 Country. The GeoIP licence item is no longer an open decision.

## Merges (old → new)

| New | Old | New | Old |
|---|---|---|---|
| 01 baseline | 01 | 24 paper-plugin | 41+44 |
| 02 reference-vectors | 02 | 25 velocity-plugin | 42+43 |
| 03 project-types | 03+04+05 | 26 presence-queries | 44a |
| 04 actor-kinds | 06+08 | 27 network-server-pages | 44b+44c |
| 05 event-storage | 07 | 28 server-deletion | 44d |
| 06 typed-events | 09+10 | 29 plugin-smoke | 45 |
| 07 trait-snapshots | 11 | 30 fixture-cutover | 46 |
| 08 session-replay | 12+13 | 31 load-scenarios | 47 |
| 09 first-touch | 14 | 32 performance-report | 48 |
| 10 session-publication | 15+16 | 33 release-rehearsal | 49 |
| 11 scheduler-maintenance | 17 | 34 retention | 50+51 |
| 12 daily-cohort-compiler | 18+19 | 35 player-distributions | 52+53 |
| 13 session-acquisition-compiler | 20+21 | 36 connection-details | 54 |
| 14 geography | 22+23 | 37 country-map | 55 |
| 15 actor-query-api | 24+25 | 38 profiles-leaderboards | 56+57 |
| 16 servers-domains | 26+27 | 39 segments | 58 |
| 17 page-foundation | 28 | 40 votes-ingest | 59+60 |
| 18 curated-pages | 29+30+31 | 41 votes-page | 61+62 |
| 19 mcp-discovery | 32 | 42 annotations | 63+64 |
| 20 java-actors | 33+34 | 43 alerts | 65+66 |
| 21 java-lifecycle | 35+36 | 44 actor-notes | 67+68+69 |
| 22 typescript-client | 37+38 | 45 bungeecord | 70 |
| 23 plugin-common | 39+40 | 46 revenue-placeholder | 71 |

Step files went from 75 (01–71 plus 44a–44d) to 46. Every step is 150 lines or fewer. The index graph, the links and the "Prerequisites" lines were regenerated from the map.

## Moved to 00-rules.md

Working rules (verification, migrations, the dashboard schema bump, user-facing text), the path aliases table, the storage boundary, the scope rule, the sessions and visits model, the reporters table, geography, the curated-page rules (one time control, titles only, no "updated/ago", design language, shared UX components), commands (bash block plus the API, MCP, client release and frontend procedures) and "Ideas for later". Steps now link to it instead of repeating these.

## Owner feedback applied

- **a. Geography is on by default.** See contradiction 2. The index and the rules state it once.
- **b. Online server deletion.** Step 28 was rewritten. The mockups confirm-delete and deleting state what is deleted (raw events, server metrics) and what is kept (player counts, sessions, profiles, retention, first entry). The tombstone keeps the name.
- **c. Scope.** A rule in 00-rules.md:
  - Player-facing cards are network-wide, with a server filter and no double counting.
  - Server-performance cards are per-server and never summed or averaged.
  - Each card in 18, 27, 34, 35, 36 and 41 states its scope.
- **d. Mockups.**
  - Glow, pills and gradients are gone. The remaining `box-shadow` is the focus ring.
  - No GeoLite2 credit text on pages, no "all times in UTC" notes, and no paying or revenue wording.
  - The heatmap fills its card.
  - Notes and sub-lines were removed (servers, server detail, confirm-delete, domains, votes, players, retention).
  - "Ago" values became absolute UTC times.
- **e. Time control.**
  - Step 17 adds `gamePageSearchSchema` and `GamePageToolbar`.
  - No per-card ranges; fixed-window cards say so in their title.
  - No subtitles and no "updated/ago" text.
  - A stale warning appears only when data is stale (states mockup: "Data is stale. Last measured 16 Dec, 23:52 UTC.").
- **f. Owner ruling on open decisions.** Ten of the eleven open decisions were decided as recommended: versions, the silent Paper-behind-proxy rule, `prism:link`, the 150 s orphan close, the tombstone name, the thresholds, `entry-reporting`, the web `page_view` country from the public request IP, `server_series_limit` and `votes: false`. The plugin READMEs carry no IP disclosure line, so step text asking for one was removed (23, 24, 25, 33). Only Budgets stays open, to be set after step 01 and before step 32 signs off.
- **g. Minecraft build layout.** The plugin is one Gradle multi-module build rooted at `plugins/minecraft` (step 23), built with `./gradlew build`; shared config lives in its version catalog and convention plugin, and steps 28, 29, 33, 40 and 45 no longer run per-module shadow builds.

## Topology and network sessions (orchestrator messages 1–2)

- **Proxy-only setups** are fully supported:
  - Network sessions, per-server visits from switches, per-server and proxy online, join host, country, platform and client version are all available.
  - Backend-only facts (TPS, MSPT, heap, chunks, entities, mobs, world size, AFK/active time, deaths) show "Not available without the Prism Paper plugin".
  - Covered in 25, 27, 29 and the states and network mockups.
- **Backend-only setups:**
  - Sessions are per-server visits.
  - Unique players, retention, countries, domains and platform stay network-wide through actor dedupe.
  - Paper detects that it is behind a proxy (`paper-global.yml proxies.velocity.enabled` / `spigot.yml settings.bungeecord`).
  - `/prism status` and the admin notice tell the owner to install the Velocity plugin.
  - The Network page shows "Sessions are counted per server visit. Install the Prism Velocity plugin to count network sessions." (24, 27, states mockup).
- **Precedence is per visit:**
  - At network scope, the proxy session is authoritative.
  - At server scope, the backend visit is authoritative.
  - A millisecond is never counted twice per actor (08, 00-rules).
- **Orphans** close at the actor's next join, or as `idle` at the next join or watermark after 150 s without events, ending at the last event seen. A quit closes as `quit` at its own time regardless of silence (08).
- **Server link:** `prism:link` maps proxy backend names to registered servers (16, 24, 25). The proxy cancels the message when a player sends it.
- **Tests:**
  - proxy-only
  - backend-only (a hop is two visits, one unique player)
  - both
  - proxy added or removed mid-history
  - proxy crash and orphan close
  - These cover 02, 08, 13, 26 and 29.
- **Not built:** the Velocity transfer-marker profile property. It is listed under ideas for later as not needed.

## Owner-approved additions (orchestrator message 3)

1. **Return KPIs** (34): D1/D7/D30 show returned / lost / window still open through the existing compiler. A wholly open window shows "Pending" and never 0%. Retention mockup: KPI cards, with Day 30 Pending.
2. **Cohort filters** (34):
   - source (actor_first_touch), country, platform, Dropped off
   - Day/Week/Month granularity
   - a fixed minimum of 20
   - a "How this is counted" box
   - immature cells show Pending
   - Retention mockup toolbar and box.
3. **Vote depth** (41): when `votes: true`, a votes-per-voter histogram and a longest-streak histogram through generic `event_count_per_actor_buckets` / `event_streak_days_buckets`. Aggregate only, with no top-voter lists. Votes mockup section.
4. **Client version and brand** (36, 24, 25):
   - Velocity sends `client_version` on `network.join` and the brand in a trait snapshot (`PlayerClientBrandEvent`).
   - Direct Paper uses `C/ClientVersions.java` and `getClientBrandName`.
   - Forwarded Paper sends neither, and the Players tables flag those players as unavailable.
   - Players mockup tables with chips.
5. **UX components** (17 builds them; used in 18, 27, 34, 35, 41):
   - Compare toggle
   - summary table (now/peak/low/median/change)
   - server-row click scoping the page
   - filter chips with counts
   - row drawer
   - Unattributed/Unknown as ordinary rows
   - Mockups:
     - network: Compare and summary beside Players online, plus a Servers card
     - servers: chips and a proxy backend row
     - players: Compare and client tables
     - votes: Compare
   - The row drawer is specified but not drawn in the mockups.
6. **Drop-off group** (34 defines `dropped_off` as first network session under 10 minutes; 35 reuses it): the Retention filter and the Players "Left within 10 minutes" bucket.
7. **Ideas for later** (00-rules.md): lag detection, join-domain drop alerts, event funnel panel, churn-risk score, profile-view audit log, heartbeat uptime KPI, plus plain-language insights and the Velocity transfer marker.
8. **Not added:** Fair Play, a chunk world map, revenue/Tebex beyond the step 46 placeholder.

## Per-game layout (owner-approved)

Game code is split by game: frontend under `F/components/games/<game>/` (every Minecraft page, component and server label moved there; shared components reach game labels through the registry in `F/lib/dimension-labels.ts`), plugins under `plugins/minecraft/{common,paper,velocity}`, and project types as data packs under `R/projecttypes/<type>/`, so only the pack loader is generic Java-free of game names (rule added to 00-rules.md).

## Open owner decisions

These mirror "Owner decisions before release" in 00-index.md. The decided items are recorded there under "Decided by owner"; this list holds only what is still open.

1. **Budgets:** set disk, replay lag, query latency and server-deletion job duration budgets after the step 01 baseline and before step 32 signs off.

## Not verified

- **Paper proxy detection keys** (`proxies.velocity.enabled`, `settings.bungeecord`): checked against docs and research notes only, not the Paper source. Step 24 re-verifies them.
- **Client APIs:** Velocity `PlayerClientBrandEvent`, and Paper `getClientBrandName` and `NetworkClient.getProtocolVersion`, were not checked against the 1.21.11 javadoc.
- **Link ordering:** the order of `prism:link` delivery versus Paper's `PlayerJoinEvent` is untested. Step 24 buffers for 10 s and step 29 tests it.
- **Mockups:** HTML structure was parse-checked, but the pages were not opened in a browser.
- **Builds:** no product build or Gradle run. This is a plan-only change.
- **Paths:** these are introduced by tasks and do not exist yet:
  - `F/components/games/minecraft/`
  - `F/components/games/minecraft/server-labels.ts`
  - `plugins/minecraft/{common,paper,velocity}`
  - `L/NuVotifierSource.java`
  - `Q/dto/CohortMatrix.java`
  - `Q/dto/PresenceResult.java`
  - `C/ClientVersions.java`
  - the moved `players/index.tsx`

## Audit round 2 (consistency)

- Geo is on by default everywhere; step 23 no longer says "Geo defaults off" (23, 00-index).
- EULA verification wording removed; the credit line stays only in docs/deploy.md and the admin geography status (14, 00-index, items 15–16 above).
- Plugin config comments in 23, 24 and 25 say only "Estimate each player's country on entry" and carry no IP wording (23, 24, 25).
- Every Minecraft page and component moved to `F/components/games/minecraft/`; generic shells stay in `F/components/` (16, 18, 27, 28, 34–38, 41, 42, 44).
- Generic components resolve labels through the registry in `F/lib/dimension-labels.ts`; the Minecraft folder registers its server resolver (16, 18, 28).
- The generic compiler takes qualifying events, streams and the entry event from pack rules; `new_joins`/`returning_joins` became `new_entries`/`returning_entries` (12).
- `pack.json` is the only page registry; `F/lib/pack-pages.ts` lists no page IDs and each game folder registers its components (17, 18, 27, 34, 41, 46).
- Generic Java client, ingest and TypeScript wire use the SECRET-only `client_ip`, bound by the pack, instead of `player_ip` and `EntryContext`; the Minecraft entry builder stays in `plugins/minecraft/common` (00-rules, 00-index, 14, 20, 23, 24, 25, 45).
- Versions: steps 01–33 use 0.3.0; step 36 releases Java 0.3.1 and bumps the plugin's client dependency with it; the TypeScript client stays 0.3.0 (00-rules, 36).
- Dependencies: 42 depends on 33 instead of 40 (no longer blocking 43); steps 35 → 36 → 37 → 38 edit the Players page in that order, stated in the 00-index graph and table (00-index, 36, 37, 38, 42).
- Retention: `client_version` is optional until step 36 and shown as unavailable before it (34).
- Step 09 describes first-touch bindings as declared by the pack instead of naming `network.join` (09).
- Step 05 no longer lists "revenue" in its out-of-scope list (05).
- Step 46's check greps the pack for revenue or Tebex wording instead of the removed page-registry names (46).
- Changelog `.gitignore` note corrected (top of this file).

## Audit round 2 (technical)

- HIGH 1: session builder decided by spike 07b (native ClickHouse SQL vs Java replay, multi-run chart); 08 is gated on the owner's ruling, no dual path ships (07b, 08, 00-index).
- HIGH 2: publication writes only changed session versions at `published_revision + 1`; no per-day re-copy; queries pin one revision (08, 10, 13, 26).
- HIGH 3: oversized (day, generation) query lists removed; readers use `published_revision` and versioned rows (11, 13, 15, 26).
- HIGH 4: deleted-server check is one indexed Postgres lookup per batch; cache only if step 32's gate is missed and the owner approves (28, 32, 00-rules).
- HIGH 5: V53 backfill split into resumable per (project, kind, month) units with a progress table V54, run by db-scheduler with no migrator lock (05).
- HIGH 6: server deletion uses materialized `server_id` (V59) with a skip index; mutation cost measured in step 32 (28, 32).
- HIGH 7: `client_ip` is SECRET-only and never falls back to the peer; sentinel tests added in ClientIpResolverTests and ClientIpSentinelTests (14, 00-rules).
- HIGH 8: step 06 split into 06a (ingest), 06b (kind-scoped queries), 06c (typed dashboard schema); the single dashboard bump is 19 → 20 in 06c (06a, 06b, 06c, 00-rules, 19, 34).
- MEDIUM 9: cohort probe cap of 2,700 joins (90 days × 30 horizons) set provisionally in QueryProperties (12).
- MEDIUM 10: actor_day backfill and reads return "building" until the backfill completes (05, 12).
- MEDIUM 11: actor_day MV filters by the active activity names table (`actor_activity_names`, V51) (05).
- MEDIUM 12: Postgres V9 repurposed to `actor_kinds.published_revision`; the V13+ numbers are taken at merge (08, 00-index).
- MEDIUM 13: heartbeat-only receipts dirty only open or pending sessions (10).
- MEDIUM 14: db-scheduler single-execution replaces hand-rolled lease columns; epoch kept as a writer fence (11, 28).
- MEDIUM 15: named tests replace rg-only checks in edited steps (05, 08, 10, 11, 14, 15, 24, 25, 28).
- MEDIUM 16: Velocity ProxyLink trusts `prism:link` only with modern forwarding; Folia code loads via an isolated source set (24, 25).
- MEDIUM 17: step 15 needs no schema bump; its tasks are validation and rendering only (15, 00-rules).
- Owner ruling: no first-slice split; all steps stay in one release (00-index).
- Owner ruling: step 32 gates now cover row-copy budget, tombstone p99, cohort probe p95, backfill unit durations and mutation metrics (32).
- Acceptance: every step file, including 00-index, is 150 lines or fewer; index graph matches step prerequisites; migration numbers are unique (CH V50–V59, PG V7–V12).

## Audit round 3 (final)

- HIGH 1: ClickHouse numbers follow step order: actor_sessions V55 (08), first-touch tables V56–V58 (09), server_id V59 (28); index table and step checks updated (00-index, 08, 09).
- HIGH 2: actor_sessions is a plain MergeTree ordered with publish_revision, so no merge drops a version; VersionCleanup removes superseded rows after the reader deadline (08, 10).
- HIGH 3: step 05 depends on 04, which its activity-names writer hooks into; graph and table updated (05, 00-index).
- HIGH 4: SessionPublisher is called by step 11's ActorBuildService, removing the 10 ↔ 11 cycle (10, 11).
- HIGH 5: step 15 targets schema 20, the single bump in 06c (15).
- HIGH 6: step 26 depends on 16 for resolveProxyBackend; graph and table updated (26, 00-index).
- MED 7: step 14 depends on 09 for actor_first_touch reads; graph and table updated (14, 00-index).
- MED 8: step 16 task 17 implements the ProxyBackendResolver port that 08 task 6 declares, with a test (08, 16).
- MED 9: V59 is one ALTER with Nullable(UUID) and its bloom_filter index; the deletion stage materializes column and index before the delete (28).
- MED 10: the pending 07b ruling is recorded in 00-index Open owner decisions item 2 and blocks 08 and so 09 and 10 (07b, 00-index).
- MED 11: step 05 registers its own ActorDayBackfillTasks cadence (every 30 s, single-execution) and applies the V53 active-names filter (05).
- MED 12: changelog HIGH 5 no longer says the backfill runs under the migrator lock (CHANGELOG-consolidation).
- MED 13: Postgres numbers in steps 39, 40, 42, 43 and 44 are the next free number at merge, per the index rule (39, 40, 42, 43, 44).
- MED 14: step 10 names VersionCleanup (task 8) as the cleaner (10).
- MED 15: step 28 extends the step 16 batch lookup with the deletion state instead of adding a second query (28).
- LOW 16: step 33's grep no longer names actor_session_days (33).
- LOW 17: duplicate credit sentence removed from step 14 (14).
- LOW 18: step 09 says "rules revision" for the touch revision (09).
- LOW 19: step 15 task 5 removes the 06c rejection of actors panels (15).
- LOW 20: changelog acceptance line says 00-index is included in the 150-line limit (CHANGELOG-consolidation).
- LOW 21: vote-sites settings component moved under F/components/games/minecraft/; alerts stays generic under project-settings (40).
- LOW 22: ActorManifestService renamed to ActorSnapshotService in 08, 10, 12, 13 and 15.
- LOW 23: 07b references to 08 tasks 1–6 and task 9 still match 08's numbering, so 07b is unchanged.

## Audit round 4: resolver port removed

- Owner ruling: the `ProxyBackendResolver` port is removed (one implementation, one caller). The session builder calls `ServerService.resolveProxyBackend(projectId, backendName)` directly (08 task 6, 16, 26, 00-index).
- New step 07c (`07c-server-registry.md`, size S, after 04) owns the servers table (Postgres V9 with proxy link), its entity and repository, and `ServerService.resolveProxyBackend`, moved from 16 tasks 1, 2 and 4 and the step 16 task 17 test.
- Ambiguous names: when two servers of one project share a `proxy_backend`, the lookup returns empty and the visits stay unattributed, keeping the owner's signature (07c task 3).
- Archived servers still resolve, so their history stays attributed (07c context).
- 08: prerequisites add 07c; task 6 calls the lookup directly with no port, no "injects it" wording and no fake; its migration is renumbered V9 → V10 (`actor_kinds.published_revision`) in task 7 and both checks.
- 16: prerequisites add 07c; the servers migration, entity and lookup leave it; the remaining tasks are renumbered 1–15; task 17 is removed and its moved-link test moves to task 6; domains migration renumbered V10 → V11 in task 10 and both checks; the registration tasks extend the 07c service and repository.
- 26: prerequisites add 07c; presence_series names the 07c lookup.
- 10 and 11 need no change: they use no server symbol and reach 07c through 08.
- 00-index: graph and table add 07c (04 → 07c → 08); 08, 16 and 26 prerequisites updated; reserved Postgres numbers become V9 07c, V10 08, V11 16, V12 28. ClickHouse numbers V50–V59 are unchanged.
- 00-rules: proxy backend names resolve through `ServerService.resolveProxyBackend` (07c).
- 07b is unchanged: its throwaway harness keeps 08 tasks 1–6 and task 9 numbering, so its references still match.
- 28 task 3 points at step 16 task 7, the renumbered batch lookup.

## 2026-12-17 · Per-game storage ruling

- Owner ruling: game data lives in game-owned tables and game Java packages. The generic core never sees a server row and talks to games through interfaces (`PartitionResolver`, `SessionTopology`). New rule "Per-game storage" in 00-rules.
- Postgres `servers` (V10, committed) is renamed to `minecraft_servers` by a new V12 (07d). V10 is not edited. V11 stays with step 08 (`actor_publication`), domains move to V13 (`minecraft_domains`, 16) and server deletion to V14 (28). Postgres numbers are reserved through V14; ClickHouse numbers are unchanged.
- New step 07d (`07d-minecraft-server-package.md`, S, after 07c) moves the server registry code to `cc.fascinated.prism.analytics.game.minecraft.server` (`A/game/minecraft/server`) and adds the `PartitionResolver` port in `A/actor/service`, which `MinecraftServerService` implements. 07c stays as history with a moved banner.
- Step 08 keeps the generic replay, the `SessionTopology` interface, the default topology and selection by pack id. Its Minecraft topology (old tasks 5–6 and the topology tests) moves to new step 08b (`08b-minecraft-session-topology.md`) in `A/game/minecraft/session`.
- Domains move to `A/game/minecraft/domain` (table `minecraft_domains`, endpoints under `/minecraft/domains`). Vote sites move to `A/game/minecraft/vote` (table `minecraft_vote_sites`, endpoints under `/minecraft/vote-sites`). Segments, annotations, alerts, notes, tags and watchlists are generic and move to `A/metadata` (package `analytics.metadata`). Server deletion cleanup for annotations, alerts and vote sites runs in `MinecraftServerDeletionService`.
- 16, 26, 27, 28, 33, 39–44 use the new names, paths and migration numbers. The machine registration route `/api/v1/servers/{id}/registration` is unchanged (plugin protocol); the project-scoped server routes move under `/minecraft/servers`.
- Frontend query files are unchanged; Minecraft components stay under `F/components/games/minecraft/`.



## 2026-12-17 · Generic core cleanup and events column ruling

- Owner ruling: the generic core names no game value. Streams are free slugs the pack declares, each with a `movesPartition` flag. The Minecraft pack declares `backend` (`movesPartition: false`) and `network` (`movesPartition: true`) (03, 08, 08b).
- Renames, history only: stream keys `toServer` → `partitionTo`, `fromServer` → `partitionFrom`, `rejoinGrace` → `grace`, `activityWindow` → `activity`; session attributes `first_server` / `last_server` → `first_partition` / `last_partition`; fixed stream names `BACKEND` / `NETWORK` → slugs `backend` / `network`; pack flag `entry` → `firstActivity`; the fixed page list `KNOWN_PAGE_IDS` → pages each pack registers, scanned from `projecttypes/*` by `BUILT_IN_TYPES` (07e).
- Pack events declare `transient` and `enriched` fields and free layer strings (03, 14).
- Query `stream` is a free slug validated against the kind's declared streams (06c, 12, 13, 15). The generic compiler's server filter and dimension are named `partition` (12, 13, 15, 26).
- Step 07e (`07e-generic-core-cleanup.md`, S, after 07d) records the cleanup code and its one-way rules rewrite migration. The migration takes the next free Postgres number at merge.
- Events column: step 28 no longer adds ClickHouse V59 `events.server_id` or its bloom index. Server deletion is a project-scoped mutation on `properties.server`. Step 32 measures it, and only then may anything be added. V59 is unused (00-index, 28, 33).
- 00-index heads corrected: Postgres V11, ClickHouse V55, dashboard schema 20.


## 2026-12-17 · Postgres renumbering for 07d

- 07d ships the `servers` rename as V13, not V12: V12 is `actor_rules_neutral_names` (the 07e rules rewrite, already in the checkout). Domains move to V14 (16) and server deletion to V15 (28). Postgres numbers are reserved through V15; ClickHouse numbers are unchanged.

## 2026-12-28 · Actor engine (05, 08–13)

- The scheduled actor builder is replaced by a continuously running engine; [actor-engine.md](../../actor-engine.md) describes it. Gone are `ActorReceiptScanner`, `ReplayInput`, `SessionPublisher`, `SessionDiff`, `VersionCleanup`, `ActorBuildService` and the tables `actor_receipts`, `actor_day`, `actor_day_backfill_progress` and `actor_activity_names` (ClickHouse V92–V106, Postgres V36 and V37). Every kind is rebuilt once after the upgrade.
- This ends "a heartbeat-only receipt dirties only open or pending sessions" (MEDIUM 13): that rule lost heartbeats of actors without an open session.
- `/actors/profile` answers for every actor that has sessions, also one that never reported a profile.
