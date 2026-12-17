# 18 · Build the Servers, Players and Domains pages

## Purpose

List registered Servers alongside the network baseline. Curate navigation and build the Players page. Show first-entry volume and mature D7 returns per domain.

## Prerequisites

Merge [14](14-geography.md), [16](16-servers-domains.md), [17](17-page-foundation.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

Dashboard documents, game-specific APIs, interpolated SQL, inferred global Folia readings and summing gauges.

A new game API, public pages and map rendering.

Raw property reconstruction, dropping missing hosts and server-specific attribution.

## Context

A/game/minecraft/server/controller/MinecraftServerController.java lists project servers by immutable UUIDv7 with name, software, versions, first_seen, last_seen and archive state. Use name for display and UUID for filters. Machine registration refreshes every five minutes.

GET pack supplies page IDs. GET actor-kinds supplies readiness. network.join belongs to the entry owner. platform is java or bedrock when known. player.* describes backend activity. Country and continent use acquisition_dimension. Raw event properties are ordinary JSON.

Only network.join carries join_host. A missing value on the first entry is permanent within retained history unless corrected by earlier activity. actor_first_touch is grouped in ClickHouse, metadata comes from the project domains API.

## Tasks

1. Register servers, players and domains in R/projecttypes/minecraft/pack.json, the only page registry, with sidebar labels Servers, Players and Domains. Register their sidebar entries and dedicated route paths in F/components/games/minecraft/index.ts. Add guarded F/routes/_app/$orgSlug/$projectSlug/{servers/index,players,domains}.tsx with guardPackPage, VIEW checks and validateSearch: gamePageSearchSchema. Each page renders GamePageToolbar and titles only. Keep generic navigation unchanged.

2. Create the Servers page in F/components/games/minecraft/{servers-page,server-comparison}.tsx and F/lib/queries/server-analytics.ts. Per-server scope throughout. Table rows: registered servers and unlinked proxy backends, with name, software, game and plugin version and reporting status. Mark a server stale after two missed registration periods (10 minutes). Offer archive and restore to administrators, never edit identity, and resolve names through the label registry (F/lib/dimension-labels.ts). Filter chips: software and status with counts. Row click opens the drawer; its action opens server detail.

3. Servers telemetry: latest minecraft.tps, minecraft.region_tps_min and minecraft.mspt grouped by server for the page range, with tick sparklines. Distinguish Folia from Paper and show unavailable for servers without the Paper plugin. Report grouped-query truncation. Never sum or average gauges across servers; per-server online and the network row come with presence queries (step 26).

4. Create the Players page in F/components/games/minecraft/{players-page,player-activity,player-geography}.tsx and F/lib/queries/players.ts. Network scope by default; the server filter narrows every card to that server's visits. Cards: Players (dau/wau/mau and stickiness), New and returning (new_actors, returning_actors), Sessions (sessions, sessions_per_actor, avg_session_ms, median_session_ms), Playtime (connected_ms; active_ms where backend activity exists, otherwise unavailable), D7 retention (cohort_size, retained_actors). The main chart has the summary table and Compare toggle. Show loading, retry, no activity, building and immature D7 states per section.

5. Players geography and platform, network scope: country and derived continent of entrants via source actors with acquisition_dimension country or continent, Unknown as its own row; platform (java, bedrock) from acquisition. With a server filter the actor set narrows to players who visited that server and each keeps their network first-touch value. Without an entry reporter for those players (Paper behind a proxy with no Prism proxy plugin) show these cards as unavailable with the plugin that provides them.

6. Create the Domains page in F/components/games/minecraft/domains-page.tsx and F/lib/queries/domain-analytics.ts. Network scope, narrowed by the server filter: actors, minecraft, acquisition_dimension join_host with new_actors for each entry date and cohort_size, retained_actors and retention at horizon_days 7 for settled dates. Trend chart with summary table, then a sortable table with mature denominator and fraction. Unattributed is a real row even when top groups are capped (reserved slot in Q/compiler/ActorAcquisitionSql.java). Immature D7 shows Pending. New actors means first retained qualifying activity across streams; backend-only entrants without network.join stay Unattributed; a return on either stream counts once per player.

7. Join grouped domain results with F/lib/queries/domains.ts only for display names and notes. Show the raw host for unlabelled entries and admin edits for labels. A building state has no group count.

8. Add F/lib/queries/{server-analytics,players,domain-analytics}.test.ts for time scope, server filter, missing telemetry, stale labels, archived filters, rename keeping UUIDs, empty registry, disabled preset, wrong pack, partial coverage and project switch. Extend T/analytics/query/compiler/ActorAcquisitionSqlTests.java for ranking, the server filter and null handling.

## Acceptance checks

Check generic deep link denial, two servers sharing a name, empty and partially built history, one time control per page and no subtitles or "updated" text.

Try generic, direct Paper, Velocity only, both and forwarded Paper alone. Verify a player counts once at network scope, a backend-only hop counts two sessions, unavailable cards name the missing plugin, and tables work on mobile.

A first entry A returning through B on day 7 remains in A. One return from two mature entrants gives 50%. Missing host then B remains Unattributed. Verify empty, unbuilt, capped, renamed and expired states.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd frontend && bun run generate-routes)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'region_tps_min|server-analytics' frontend/src
rg -n 'players|projectPackQuery' frontend/src/routes
rg -n 'Unattributed|join_host' frontend/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-18-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-18-build.log"
```

## Hand-off

The Servers route exposes stable IDs and per-server rows. Detail links and online counts are added with presence queries.

Players uses typed structured requests in a dedicated route at network scope with an optional server filter. Entry geography stays network first touch.

Domains uses the same scoped entry cohort relation for totals, trend and drill-down. No value lives on a base actor row.
