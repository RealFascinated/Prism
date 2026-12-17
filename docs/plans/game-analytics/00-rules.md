# Game analytics · rules every step inherits

Each step file plus this file is a complete work order. A step never repeats these rules; where a step disagrees with this file, this file wins and the step is a bug to fix.

## Working rules

- Read AGENTS.md and the skills a step names. Do not commit. Use tabs, braces, full names and only meaningful Javadoc or TSDoc. Check `common` helpers before writing one.
- The Minecraft plugin is one Gradle multi-module build rooted at `clients/minecraft` (step 23 creates it, with `settings.gradle.kts`, the version catalog and a convention plugin). Build all modules with `./gradlew build` from that directory; it produces the paper and velocity shadow jars. No step adds a per-module build command or repeats shared build config.
- One implementation. No fallbacks, compatibility paths, dual reads or writes, feature modes, caching, rate limits, session IDs, actor linking or aliasing, public dashboards or per-actor erasure. Exception: step 28 may add a small deleted-server cache only when step 32 reports the ingest gate missed and the owner approves it.
- Bind the authorized project (from the session or API key, never the request body) and the actor kind in every analytics scan and subquery.
- Shared code takes dimensions as data. Only a game folder (`F/components/games/<game>/`, `clients/<game>/`) or a project-type pack (`R/projecttypes/<type>/`) may name game-specific values such as `join_host` or `java|bedrock`; the session builder, first-touch, retention compiler, geography and the `actors` query source stay generic. Stream slugs, layers and event flags (`firstActivity`, `transient`, `enriched`) are free values the pack declares; the core validates them against the pack and never hard-codes one.
- Game pages are dedicated handmade routes that read through the structured query API and its compiler. No dashboard template catalogue, no page-only panel types and no per-page SQL. When a page needs a shape the compiler lacks, extend the compiler generically and test it on a generic project too.
- The compiler keeps the `actors` source for custom dashboards and MCP. Definition shape changes bump `schema_version` exactly once in this plan: step 06c (v19 → v20, typed event queries and the additive `actors` shape). Step 15 adds the execution of that shape without a bump. API-only shapes (presence, cohort matrix, distributions, segment comparison, actor samples) are rejected by dashboard validation and need no bump.
- User-facing text (UI, API docs, errors, plugin messages, config comments) says only what the reader needs to use or fix something. Config comments describe the setting and its range for server owners, never internals.
- Benchmarks measure and report. On a missed budget, stop and hand the numbers to the owner; never tune in the same step.

## Path aliases

Paths are relative to the repository root. Braces expand filenames. Files and symbols a task introduces are new, including their tests; everything else exists in the checkout or comes from a prerequisite step.

| Alias | Path | Alias | Path |
|---|---|---|---|
| `B` | `backend/src/main/java/cc/fascinated/prism` | `R` | `backend/src/main/resources` |
| `A` | `B/analytics` | `T` | `backend/src/test/java/cc/fascinated/prism` |
| `Q` | `A/query` | `F` | `frontend/src` |
| `D` | `A/dashboard` | `J` | `clients/java/src/main/java/cc/fascinated/prism/client` |
| `I` | `A/ingest` | `U` | `clients/typescript/src` |
| `M` | `B/platform/mcp` | `K` | `clients/minecraft` (new) |
| `P` | `B/tenancy/project` | `C`, `L`, `V` | `clients/minecraft/{common,paper,velocity}/src/main/java/cc/fascinated/prism/minecraft/{,paper,velocity}` |

## Storage

- Analysed per-actor data lives in ClickHouse. Small mutable, relational or human-edited data lives in Postgres. Never write per-actor ingest data to Postgres.
- Acquisition (first touch: join domain, country, platform) lives only in its own generic table, `actor_first_touch` with `actor_touch_bindings`. Never add acquisition columns to `actor_day`, `actor_sessions` or events.
- Game data follows Per-game storage below. Properties stay native ClickHouse JSON.
- **Per-game storage.** Game data gets game-prefixed Postgres tables (`minecraft_servers`, `minecraft_domains`, `minecraft_vote_sites`) and, if ever needed, game-prefixed ClickHouse tables. Game Java lives in `A/game/<game>/` (Minecraft: `A/game/minecraft/`), with tests under the mirrored `T/analytics/game/<game>/`. The generic core depends only on interfaces it defines (`PartitionResolver`, `SessionTopology`), never on a game package. Shared code never names a game. Generic actor and project metadata (segments, annotations, alerts, notes, tags, watchlists) lives in `A/metadata` (package `analytics.metadata`).
- Every schema change is a new numbered file: Flyway in `R/db/migration/postgres/`, the in-house migrator in `R/db/migration/clickhouse/` with one retry-safe statement per file. Before editing, confirm the number is free (the checkout heads are Postgres V13 and ClickHouse V55, dashboard schema 20; the reserved numbers are listed in the index). Never edit an applied migration and never reset dev volumes.

## Scope: network and per-server

No configuration and no modes. Every card and metric belongs to exactly one scope, and each page step states it.

- **Network scope** (default for player-facing metrics): players, new and returning, sessions, session length, playtime, retention, churn, online now (CCU), peak (PCU), countries, join domains, platform and first touch. Network means the whole project across every server. A single-server project is that server on the same code path. A server filter narrows these metrics to one server's visits.
- **Per-server scope** (server performance): TPS, MSPT, heap, chunks, entities, mobs, world size and per-server online. Never sum or average these into a network figure. Network surfaces show one row per server or the worst value, labelled as such.
- Nothing is double counted. A player counts once at network scope however many servers they touch; per-server views count per-server visits.

## Sessions and visits

There is one session design and no time-gap merge across servers anywhere.

- **Network sessions come only from a proxy reporter** (Velocity, later BungeeCord). `network.join` is sent on the player's first backend connect (`previousServer == null`) and carries the initial backend as `to_server`; `network.switch` carries `from_server` and `to_server`; `network.quit` carries the last backend as `from_server` and the quit reason; `server` is always the reporting plugin's own ID; `network.heartbeat` keeps presence fresh. A switch is never a new session. The proxy's rejoin grace (default 1m, frozen on `network.join`) joins a quit and the next `network.join` within the grace into one session; it covers quick reconnects only.
- **Per-server visits** come from the backend plugin's `player.join`/`player.quit` (the backend's own rejoin grace merges same-server reconnects only). For backends without the Paper plugin, visits come from the proxy's join, switch and quit events. Proxy backend names resolve to registered servers through `PartitionResolver` (steps 07d and 08b), filled by the `prism:link` registration (steps 16 and 25).
- **Backend-only installs** (backend plugins, no Prism proxy plugin): each server visit is a session. A hop between servers is two sessions; unique players, retention, countries, join domains and platform stay network-wide because they are counted per actor.
- **Precedence is per visit, never a project flag**, so mixed setups and a proxy added or removed mid-history work without settings:
  - Network scope: a proxy session is authoritative. A backend visit becomes its own network session only when its connected range does not intersect a proxy session of the same actor.
  - Server scope: a backend visit is authoritative. A proxy-derived visit counts for a server only when it does not intersect a backend visit of the same actor on that server.
  - Intersection means a positive overlap of connected ranges; touching ends do not overlap. On equal timestamps the authoritative source wins. Network-scope rows of one actor never count the same millisecond twice: a later-starting overlapping row excludes time already covered (ties by start, then server ID).
- **Orphans**: the builder closes an open session at the actor's next join on the same stream. A quit closes it as `quit` at its own time, however long the silence before it; a heartbeat after silence continues it. Only a join or the watermark arriving after the preset idle timeout (150 s, five missed heartbeats) without events closes it as `idle`. The end is always the last event seen, never "now".
- **Active (non-AFK) time** comes only from backend activity reports. Network-scope active time clips backend activity into the proxy session; proxy-only installs show it as unavailable.
- **Online now and peak** count distinct actors with an open network-scope session (network) or an open visit on that server (per-server), as of the stated timestamp.

## Reporters

One reporter per fact. Never add an overlapping source.

| Fact | Reporter |
|---|---|
| `network.join/heartbeat/switch/quit`, `join_host`, `platform`, transient `client_ip`, `minecraft.proxy_online` | The Prism proxy plugin. A Paper server not behind a proxy reports `network.join` itself (layer `direct`). |
| `player.join/heartbeat/quit/death`, activity, client brand and version, ping | The Paper plugin on that server. |
| TPS, MSPT, heap, chunks, entities, mobs, world size, `minecraft.online` | The Paper plugin on that server. |

A Paper server behind a proxy (detected from `config/paper-global.yml` `proxies.velocity.enabled` or `spigot.yml` `settings.bungeecord`) never sends `network.join` and keeps reporting its own backend facts. Without a Prism proxy plugin, entry facts (join domain, country, platform) are not observed for those players. Without the Paper plugin, backend facts are shown as unavailable, never as zero or broken.

## Geography

Country is resolved on the backend from the transient SECRET `client_ip` field, which the project-type pack allows only on events that declare it `transient` (Minecraft: `network.join`), with one GeoIP database (MaxMind GeoLite2 Country, MMDB, needs an admin-set license key). The IP is never stored or logged. Geography is on by default (`geo.enabled: true`) and can be turned off. Pages show no provider attribution; the licence credit lives only in docs/deploy.md and the admin geography status.

A player's address is a secret in transit. Only the explicit `client_ip` field supplies it, and a server's own peer address is never used as a player's. Each step that touches it must pass a sentinel test: a unique sentinel address must never appear in logs (DEBUG on), error bodies and ProblemWriter output, springdoc examples and openapi.json, the generated client's toString, MCP output or stored rows.

## Curated pages

Network, Players, Domains, Retention, Servers, Server detail and Votes share these rules.

- One page-level time control: `PageToolbar` with the dashboards' `TimeRangePicker` and `RefreshControl` (refresh button and auto-refresh interval), the same placement, and URL search state from `timeRangeSearchSchema` plus `refresh`, like `F/components/static-dashboard-viewer.tsx`. No per-card range dropdowns. A card with a fixed window says so in its title (for example "Online now", "Last 30 days").
- Titles only: no subtitles or descriptive lines under page or card titles. No "updated at" or "Xs ago" text; the refresh control replaces it. Show a warning only when data is genuinely stale.
- Use the real frontend design language: no glowing dots, pills, gradients or glows. Absolute times use `formatDateTime` from `F/lib/format.ts`; no "all times in UTC" notes.
- Shared table and chart behaviour from step 17: Compare toggle on time charts, a summary table beside the main chart (now, peak, low, median, change), click a server row to scope the page to that server, filter chips with counts above tables, a row detail drawer, and Unattributed (missing join domain) or Unknown (missing country) as their own rows.
- No paying, payer, revenue or ARPU wording outside step 46.

## Commands

Run from the repository root. Long commands go to the background and are awaited, or run in the foreground with a bounded timeout. Never poll by command text. Read only log tails.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
# Migration steps, before editing: the planned numbers are free.
test -z "$(find backend/src/main/resources/db/migration -name 'V<n>__*.sql' -print)"
# Every Gradle run uses the shared lock and its own log.
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-<step>-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-<step>-build.log"
```

- **API changes**: follow the api-endpoint skill. Session routes use `AccessService`, `@SessionRequired`, `@CurrentUser` and `@CsrfHeader` on writes; ingest stays on API-key authentication. Short springdoc summaries, typed annotations and stable `ApiException` codes. Regenerate `backend/openapi.json` (`exportOpenApi`) and `F/api/schema.d.ts` (`bun run generate:api`), then check consumers and `T/OpenApiSpecTests.java`.
- **MCP changes**: follow the mcp-sync skill in the same step. Align `R/mcp/guide` topics, `M/guide/{GuideTopic,GuidePlaceholders}.java`, preview hints, prompts, resources and `R/application.yml` instructions; source limits and enums from code; protect every tool with `@RequiresScope` and project access; update `docs/mcp.md`, `mcp-eval/prompts.ts` and `T/platform/mcp/guide/DashboardGuideTests.java`. For guide, tool text or instruction changes, run the seeded evaluation per `mcp-eval/README.md` against an isolated dev project: `(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")`.
- **Client releases**: update `F/components/getting-started.tsx` and the client README with `prism-analytics-client@0.3.0` and `cc.fascinated.prism:prism-client:0.3.0` from `https://maven.fascinated.cc/releases` (steps 01–33). Step 36 moves only the Java client and the Minecraft plugin's client dependency to `0.3.1` (ping); the TypeScript client stays `0.3.0`. Do not publish from an intermediate merge.
- **Frontend**: `(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)`; add `bun run generate-routes` when routes change.

## Ideas for later

Not planned: lag detection, join-domain drop alerts, an event funnel panel, a churn-risk score, a profile-view audit log, a heartbeat uptime KPI, plain-language insights and a Velocity transfer-marker profile property (not needed: the proxy reports network sessions itself).
