# Game analytics · build order

Build typed actor analytics once, then curate private views by project type. Minecraft ships first with Paper, Folia and Velocity. Generic projects keep their normal landing page and navigation. Custom dashboards and MCP use the same structured compiler.

Every step inherits [00-rules.md](00-rules.md): storage, scope, sessions, reporters, geography, curated-page rules and the shared commands live there and nowhere else. Each linked file is an independent work order; start it only after its listed merges, including their transitive prerequisites. S means one contained change, M one feature with integration tests, L one focused cross-layer contract or state machine. Steps 01–33 form one coordinated release, including the letter-suffixed steps (06a–06c, 07b, 07c, 07d, 07e, 08b). Steps 34–46 are later, with 46 a decision only. Steps 01, 07b, 32 and 33 are separate pass-or-stop gates.

## Dependency graph

```text
01 ← —             02 ← 01            03 ← 01            04 ← 03            05 ← 02,04         06a ← 04,05
06b ← 04,05        06c ← 06a,06b      07 ← 06c           07b ← 02,05        07c ← 04   07d ← 07c   07e ← 07d           08 ← 02,04,05,07b  08b ← 07d,08  09 ← 06c,08
10 ← 06c,08,08b,09     11 ← 09,10         12 ← 11            13 ← 12            14 ← 03,06a,09     15 ← 13,14
16 ← 06c,07d,08,09     17 ← 03,15         18 ← 14,16,17      19 ← 14,15,16      20 ← 14,16         21 ← 20
22 ← 14            23 ← 21            24 ← 23            25 ← 23,24         26 ← 07d,13,14,15,16   27 ← 18,24,25,26
28 ← 16,19,27      29 ← 28            30 ← 15,22,29      31 ← 30            32 ← 31            33 ← 07,32
34 ← 33            35 ← 33,34         36 ← 33,35         37 ← 33,36         38 ← 33,37         39 ← 33
40 ← 39            41 ← 34,35,40      42 ← 33            43 ← 42            44 ← 38,43         45 ← 33
46 ← 33
```

Steps 35, 36, 37 and 38 all edit the Players page and run in that order: 35 → 36 → 37 → 38.

## Steps

| Step | Area | Size | Start after |
|---|---|---|---|
| [01 · Measure the unchanged system before development](01-baseline.md) | Performance | M | Baseline checkout |
| [02 · Freeze independent data and expected results](02-reference-vectors.md) | Test | M | 01 |
| [03 · Add project types, their packs and the type picker](03-project-types.md) | Full stack | L | 01 |
| [04 · Register actor kinds and edit their rules in settings](04-actor-kinds.md) | Full stack | L | 03 |
| [05 · Add typed event storage, retry-safe daily facts and a resumable backfill](05-event-storage.md) | Storage | M | 02, 04 |
| [06a · Ingest events with actor kinds](06a-ingest-actor-kind.md) | Ingest | L | 04, 05 |
| [06b · Query events and variables by actor kind](06b-kind-scoped-queries.md) | Query | L | 04, 05 |
| [06c · Typed dashboard schema v20, editor, MCP and clients](06c-typed-dashboard-schema.md) | Full stack | L | 06a, 06b |
| [07 · Store and read latest actor traits](07-trait-snapshots.md) | Backend | S | 06c |
| [07b · Spike native ClickHouse sessionisation against the Java replay](07b-session-builder-spike.md) | Spike | M | 02, 05 |
| [07c · Register the server table and its proxy-backend lookup](07c-server-registry.md) | Backend and Storage | S | 04 |
| [07d · Move the server registry into the Minecraft package](07d-minecraft-server-package.md) | Backend and Storage | S | 07c |
| [07e · Generic core cleanup](07e-generic-core-cleanup.md) | Backend | S | 07d |
| [08 · Replay sessions and publish versioned session rows](08-session-replay.md) | Backend and Storage | L | 02, 04, 05, 07b |
| [08b · Minecraft session topology](08b-minecraft-session-topology.md) | Backend | M | 07d, 08 |
| [09 · Materialize bounded first activity dimensions separately](09-first-touch.md) (tables shipped; repair in 11) | Storage | L | 06c, 08 |
| [10 · Scan receipts and publish session versions](10-session-publication.md) | Backend | L | 06c, 08, 08b, 09 |
| [11 · Coordinate builds, retention, reconciliation and deletion](11-scheduler-maintenance.md) | Backend | L | 09, 10 |
| [12 · Compile daily actor facts and cohorts](12-daily-cohort-compiler.md) | Query | L | 11 |
| [13 · Compile sessions and acquisition](13-session-acquisition-compiler.md) | Query | L | 12 |
| [14 · Resolve the country from the join IP](14-geography.md) | Platform and Ingest | L | 03, 06a, 09 |
| [15 · Expose actor queries to dashboards and the editor](15-actor-query-api.md) | Query and Frontend | L | 13, 14 |
| [16 · Register servers and join domains](16-servers-domains.md) | Backend | L | 06c, 07d, 08, 09 |
| [17 · Build typed query helpers and pack-driven page navigation](17-page-foundation.md) | Frontend | M | 03, 15 |
| [18 · Build the Servers, Players and Domains pages](18-curated-pages.md) | Full stack | L | 14, 16, 17 |
| [19 · Complete scoped actor discovery and dashboard authoring in MCP](19-mcp-discovery.md) | MCP | M | 14, 15, 16 |
| [20 · Java client: actors, server registration and delivery health](20-java-actors.md) | Java | L | 14, 16 |
| [21 · Java client: actor lifecycle and collectors](21-java-lifecycle.md) | Java | L | 20 |
| [22 · TypeScript client and browser tracker for actors](22-typescript-client.md) | TypeScript | L | 14 |
| [23 · Minecraft plugin modules and shared core](23-plugin-common.md) | Plugin | L | 21 |
| [24 · Paper plugin: player events and server telemetry](24-paper-plugin.md) | Plugin | L | 23 |
| [25 · Velocity plugin: network sessions, visits and Bedrock](25-velocity-plugin.md) | Plugin | L | 23, 24 |
| [26 · Compile distinct reach, current presence and timestamped peaks](26-presence-queries.md) | Query | M | 07d, 13, 14, 15, 16 |
| [27 · Network page and server detail](27-network-server-pages.md) | Full stack | L | 18, 24, 25, 26 |
| [28 · Delete a server's events and metrics online](28-server-deletion.md) | Storage and API | L | 16, 19, 27 |
| [29 · Verify both plugin jars and the reporting matrix](29-plugin-smoke.md) | Plugin QA | L | 28 |
| [30 · Retire the simulator after replacing its test coverage](30-fixture-cutover.md) | Test | M | 15, 22, 29 |
| [31 · Prepare reproducible actor workloads and correctness probes](31-load-scenarios.md) | Performance | M | 30 |
| [32 · Measure the finished build and report pass or stop](32-performance-report.md) | Performance | L | 31 |
| [33 · Rehearse the one-way release with retained projects](33-release-rehearsal.md) | Release | M | 07, 32 |
| [34 · Retention matrix, return KPIs and the Retention page](34-retention.md) | Query and Frontend | L | 33 |
| [35 · Activity distributions and Players additions](35-player-distributions.md) | Query and Frontend | L | 33, 34 |
| [36 · Sample player latency and report client brand and version](36-connection-details.md) | Plugin and query | M | 33, 35 |
| [37 · Render a country map within Players](37-country-map.md) | Frontend | M | 33, 36 |
| [38 · Actor profile and leaderboards](38-profiles-leaderboards.md) | Frontend | L | 33, 37 |
| [39 · Store bounded reusable segment predicates](39-segments.md) | Backend | M | 33 |
| [40 · Vote sites and the NuVotifier adapter](40-votes-ingest.md) | Backend and Plugin | L | 39 |
| [41 · Vote comparison, vote depth and the Votes page](41-votes-page.md) | Query and Frontend | L | 34, 35, 40 |
| [42 · Annotations and chart markers](42-annotations.md) | Full stack | L | 33 |
| [43 · Alert rules and evaluation](43-alerts.md) | Backend | L | 42 |
| [44 · Actor notes, tags and watchlists](44-actor-notes.md) | Backend | L | 38, 43 |
| [45 · Add a later BungeeCord adapter under the same ownership rules](45-bungeecord.md) | Plugin | M | 33 |
| [46 · Reserve a future owner decision on revenue and Tebex](46-revenue-placeholder.md) | Owner | S | 33 |

## Reserved migration numbers

The checkout heads are Postgres V14, ClickHouse V55 and dashboard schema 20. Postgres numbers are reserved only through V17. Later Postgres numbers are taken at merge time, as the next free number in `backend/src/main/resources/db/migration/postgres`. ClickHouse numbers are fixed in the table below and ascend in step order (05, 08, 09). The 07e rules rewrite is V12 and is already in the checkout.

| Postgres | Step | ClickHouse | Step |
|---|---|---|---|
| V7 `projects.type` | 03 | V50 event `actor_kind` | 05 |
| V8 `actor_kinds` | 04 | V51 `actor_activity_names` | 05 |
| V10 `servers` (with proxy link) | 07c | V52 `actor_day` | 05 |
| V11 `actor_kinds.published_revision` | 08 | V53 `actor_day_mv` | 05 |
| V12 `actor_kinds` stored rules rewrite (done) | 07e | V54 `actor_day_backfill_progress` | 05 |
| V13 rename `servers` to `minecraft_servers` | 07d | V55 `actor_sessions` | 08 |
| V15 `actor_kinds.last_attempted_at` | 11 | | |
| V16 `minecraft_domains` | 16 | V56 `actor_touch_bindings` | 09 |
| V17 minecraft server deletion state | 28 | | |
| | | V57 `actor_first_touch` | 09 |
| | | V58 `actor_first_touch_mv` | 09 |
| | | V59 unused (28 adds no events column) | 28 |

Dashboard schema: v20 in step 06c (typed event queries and the additive `actors` shape). Step 15 adds the execution of that shape without a bump. Curated pages need no bump.

## Corrections to the initial spec

- Project `type` lives in Postgres (`projects.type`, default `'generic'`, one type per project). Type selects validated declarative packs and page IDs; enabling a preset copies rules. Adding a pack never adds tables; a game's own tables follow Per-game storage in 00-rules.
- Network, Players, Domains, Retention, Servers, Server detail and Votes are dedicated handmade pages on the structured query API and compiler. No dashboard template catalogue, no page-only panel types, no per-page SQL; missing shapes extend the compiler generically. Network leads Minecraft navigation and Overview stays reachable.
- The servers registry stores a plugin-generated UUIDv7 and the editable `server.name`. The UUID is the event property, metric label and session partition; pages show the name. A backend links to its proxy through the `prism:link` plugin message so proxy-derived and backend visits land on one server.
- Sessions follow rules "Sessions and visits": network sessions come only from a proxy reporter, a switch is never a new session, backend-only installs count each server visit as a session, and precedence is per visit. This replaces both the spec's "no cross-server grace" and the earlier proposal of a cross-server time-gap merge, which is removed everywhere.
- Player-facing metrics are network-wide by default with an optional server filter; server-performance metrics are per-server and never summed or averaged.
- Country is resolved on the backend from the transient SECRET `client_ip` field, which the pack allows only on events that declare it `transient` (Minecraft: `network.join`), with one database (MaxMind GeoLite2 Country, MMDB, needs an admin-set license key). Geography is on by default (opt-out). The IP is never stored or logged. Pages carry no provider credit.
- Bedrock players (Geyser/Floodgate) keep their runtime UUID as a same-kind actor with a `platform` property; accounts are never linked.
- Server deletion removes only the server's raw events and server metrics, online and resumable, behind a tombstone (step 28). Sessions, `actor_day`, `actor_first_touch`, traits (Postgres `actor_traits`, keyed by actor, not server) and `events_hourly` stay; there is no pause, fence or rebuild.
- Votes use NuVotifier behind a provider interface with the config boolean `votes`. Revenue and Tebex are only the step 46 placeholder.
- Removed from the plan: advancements, command-usage events, playtime per world and plain-language insights (one "ideas for later" line in the rules).
- Plugin commands are `/prism status|info|reload` plus admin join notices. Modules are common, paper (with Folia) and velocity in one Gradle build rooted at `plugins/minecraft` (created by step 23, built with `./gradlew build`); BungeeCord is step 45.

## Storage boundary

ClickHouse owns all measured data filtered, grouped or counted across actors: flat native JSON on events, generic `actor_day` and `actor_sessions`, and first-touch values only in `actor_first_touch` (`argMinMerge` by project, kind, revision, actor and dimension). Only `network.join` supplies acquisition values; a missing host is Unattributed and a missing country Unknown. Session rows are versioned by `publish_revision`; readers pin one published revision and never see a partially published one. The latest complete trait snapshot of each actor lives in Postgres `actor_traits`.

Postgres owns project type, actor rules, progress, the published revision, Minecraft servers and their links (`minecraft_servers`), Minecraft domains (`minecraft_domains`), segments, Minecraft vote sites (`minecraft_vote_sites`), annotations, alerts, notes, tags and watchlists. Never write per-actor ingest rows there.

## Owner decisions before release

### Decided by owner

Each item is decided as recommended. The recommendation is the ruling.

- Versions: Java 25, Paper/Folia 1.21.11, Velocity 3.4, SDK 0.3.0 (0.3.1 for ping in step 36) and plugin 0.1.0.
- Paper behind a proxy without the Prism proxy plugin stays silent on `network.join`, so join domain, country, platform and client version are unavailable for those players, and the plugin tells the owner to install the proxy plugin. Letting Paper report them only when no proxy is present would be a second reporter for the same fact.
- Server link: the `prism:link` plugin message from the proxy to backends is approved. It is the only exact way to map a proxy's backend names to registered servers. The proxy cancels the message when a client sends it.
- Orphan close: 150 s idle timeout (five missed 30 s heartbeats), applied at the next join or the watermark; a quit closes at its own time. Same value as the presence stale threshold.
- Deleted servers keep the name on the tombstone, so sessions show "Deleted server (name)".
- Thresholds: drop-off at 10 minutes (the first-session early drop-off moved from 5 to 10 minutes to match), minimum cohort size 20, 5-minute registration and 7 days of allowed lateness for retention.
- Paper `entry-reporting: auto|on|off`: the override stays for nonstandard proxies that set neither forwarding flag; auto is the default.
- Web geography: PUBLIC web `page_view` country is resolved from the request address through the same database. It is not the transient `client_ip` field.
- Ingest: over-cap server-labelled metric samples are rejected with `server_series_limit`.
- Votes: `votes: false` by default, because it needs NuVotifier.
- Plugin READMEs carry no IP disclosure line.
- GeoIP is MaxMind GeoLite2 Country on the backend; the admin supplies the MaxMind account id and license key.
- Session builder (step 07b spike): the JVM per-actor replay ships, and steps 08 tasks 1–6 are built as written. The native ClickHouse SQL builder and its harness are dropped, so no dual path ships. Evidence: parity identical on all 11 vectors; tier S (3 runs) native 43–45 s against replay 11.5–11.8 s wall, 6.4x bytes and about 9x CPU; tier M (1 run, 32.4M events) native about 1783 s against replay about 363 s ClickHouse time. Caveats: M has no repeat runs and no late-event row count; the replay timing includes a TypeScript harness; the JVM version was not measured.

### Decided in technical audit round 2

- No first-slice split: all steps stay in one release. Step 06 is split into 06a, 06b and 06c, each with its own acceptance check.
- Session builder: step 07b measures a native ClickHouse SQL builder against the Java replay. The owner rules from its numbers; only one builder ships. The ruling is recorded under Decided by owner.
- Publication writes only changed session versions, never a re-copy of a day; readers pin one published revision. Deleted-server check: one indexed lookup per batch; a cache only if step 32's ingest gate is missed and the owner approves it (pre-approved).
- V53 backfill: resumable background units per project and month; migrations only create the progress table. Server deletion: a project-scoped mutation on `properties.server` with no events column (V59 stays unused); step 32 measures it, and only then may anything be added.
- Client IP: sentinel tests wherever the field is handled (00-rules, Geography). Dashboard schema: one bump, 19 → 20, in 06c. Postgres numbers are reserved only through V17.

### Decided 2026-12-17

- Generic core cleanup (step 07e): streams are free pack-declared slugs with a per-stream `movesPartition` flag; pack events declare `transient` and `enriched` fields and `firstActivity`; each pack registers its own pages. The query `stream` is a free slug validated against the kind's streams, and the generic compiler names its filter and dimension `partition`. A one-way Postgres migration rewrites the stored rule keys.
- Events column: step 28 adds no `server_id` column or index (V59 is unused). Server deletion is a project-scoped mutation on the native JSON subcolumn `properties.server`. Step 32 measures it, and only then may anything be added.

### Open owner decisions

1. Budgets: set disk, replay lag, query latency and server-deletion job duration budgets after the step 01 baseline and before step 32 signs off. The step 12 cohort probe cap (2,700) is provisional under this item.
2. Web first touch: the generic pack marks web `page_view` `firstActivity` false, yet step 09 binds `utm_source` and `country` to it. Decide whether `page_view` becomes the first-activity event before step 11 installs that binding.