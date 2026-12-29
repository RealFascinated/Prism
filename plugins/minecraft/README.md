# Prism Minecraft plugins

One Gradle build for the Paper/Folia, Velocity and BungeeCord plugins. Run every task from this directory:

```bash
./gradlew build
```

The build produces one shadow jar per server platform: `paper/build/libs/paper-<version>-all.jar` (Paper and Folia) `velocity/build/libs/velocity-<version>-all.jar` and `bungeecord/build/libs/bungeecord-<version>-all.jar`.

## Artifacts and fixtures

The three jars are the plugin: `paper` (Paper and Folia), `velocity` and `bungeecord` (BungeeCord and Waterfall). Both bundle this repository's Java client, so a server only needs the jar for its platform.

The expected results the plugin's events must produce are pinned in `clients/test-vectors/actors.json` (sessions, topology, membership, retention, wire windows), which the backend tests replay.

## Smoke test

`scripts/smoke.sh` boots real servers with the built jars and checks the plugin against a Prism backend. Run it by hand before tagging a release; CI does not run it. It needs the jars from `./gradlew build` and a project API key:

```bash
PRISM_API_KEY=<secret project key> PRISM_URL=https://prism.example.com/api bash scripts/smoke.sh
```

`PRISM_URL` defaults to `http://localhost:8080/api`. `SMOKE_PLATFORMS` limits the run to a subset of `paper folia velocity bungeecord`. The script downloads the pinned runtimes (Paper 1.21.11 build 133, Folia 1.21.11 build 14, Velocity 3.4.0 build 566, Waterfall 1.21 build 615) from the PaperMC fill API into `$TMPDIR/prism-smoke/cache`, checks each SHA-256, accepts the EULA in its own run directory and starts each server offline. For each platform it checks that the plugin loads without Floodgate or Geyser, writes its config sections, reports Healthy through `/prism status` (`/prismv status` on Velocity, `/prismb status` on BungeeCord), applies `reload`, shows a last error for an unreachable backend and a rejected key, recovers after the key is restored, keeps the key out of the server log, shows no plugin errors or tick-lag warnings, and exits cleanly on `stop` (`shutdown` on Velocity, `end` on BungeeCord). It does not connect a player, so the join, region transfer, deleted-server and admin join notice paths are not covered by it; the unit tests in `common`, `paper`, `velocity` and `bungeecord` cover those.

## Modules

- `common` holds everything the platforms share, split into sub-packages under `cc.fascinated.prism.minecraft`: `config` (config.yml model, loading and server id), `platform` (ports the platform adapters implement: log, scheduler, sender), `entry` (join handling, host normalization and the Bedrock bridge detector), `proxy` (player session tracking and online count for Velocity and BungeeCord), `lifecycle` (runtime, activity and backend lifecycle), `command`, `status`, `notice` (admin notices), `destination` (delivery to prism-client) and `support` (test fixtures, test sources only). It depends on `prism-client` and Configurate (`configurate-yaml`, which parses `config.yml`) only. It must not import any Paper, Folia or Velocity class.
- `paper` holds the Paper entry point (`PrismPlugin`, at `cc.fascinated.prism.minecraft.paper`) and the Folia-only source set (`src/folia`). Its sub-packages are `listener` (Bukkit event listeners), `entry` (proxy link and entry ownership), `platform` (adapters over the Paper API), `scheduler` (`ServerTasks`, plus `FoliaTasks` in the Folia source set) and `collector` (server readings, plus `FoliaTicks` in the Folia source set). Folia classes are loaded by name through `Class.forName`, so their names are strings in `ServerTasks` and `ServerCollectors`; `FoliaIsolationTest` checks that no Paper class links to them.
- `velocity` holds the Velocity `@Plugin` entry point and the adapters that call the Velocity API.
- `bungeecord` holds the BungeeCord and Waterfall `Plugin` entry point (`PrismBungee`), its `bungee.yml` descriptor, the event listener, the command and scheduler adapters. It has no `config.yml` of its own: the config file is written from `ProxyConfig` in `common` on first start.

Each platform jar contains `common` and the private dependencies (`prism-client`, Jackson and Configurate), relocated under `cc.fascinated.prism.minecraft.libs`. The server APIs are compile-only and never shipped.

The composite build includes `../../clients/java`, so `prism-client` always comes from this repository's Java client.

## Local test server

Run a Paper or Velocity server by hand against the built jars. The `test-server/` directory is git-ignored (see the repository `.gitignore`):

```bash
./gradlew build
mkdir -p test-server/paper/plugins
cp paper/build/libs/paper-0.1.9-all.jar test-server/paper/plugins/
```

Place a Paper server jar in `test-server/paper/` and start it there with `java -jar paper.jar nogui`. Velocity works the same way with `test-server/velocity/plugins/` and `velocity-0.1.9-all.jar`. Delete a server's `logs/` and world folders to reset it.

## Configuration

On first start, Prism writes `config.yml` into the plugin's data folder (`plugins/Prism/` on Paper, the plugin's data directory on Velocity). Every setting is written with a comment that says what it does and the values it accepts. Enter your project key and a server name before first use. Update `prism.url` if you run your own Prism instance. Keys you remove are added back on the next start, and keys you no longer use are removed with a log line.

To change the display name in Prism, open **Servers**, open the server’s menu and choose **Rename**. This keeps the server ID and history. Once you rename a server in Prism, changes to `server.name` in the plugin configuration no longer change its display name.

Velocity and BungeeCord report network joins and proxy online counts. Both proxies accept the same keys. Its config accepts rejoin grace and online collection settings. Paper also accepts activity and server performance settings. Paper reports network joins automatically when both proxy forwarding flags are disabled. If a flag cannot be read and neither confirms forwarding, `/prism status` and the admin notice explain which settings to check.

Backends behind BungeeCord or legacy Velocity forwarding only link to their proxy when `prism.api-key` is the same on every such backend and on all proxies. Update the Prism plugin on the backends and the proxies together, and keep the backend ports firewalled so players can only connect through a proxy.

This is the `config.yml` Paper writes on first start. Velocity writes the same file with only the keys it uses (`prism`, `server`, `geo`, `sessions.rejoin-grace`, `collectors.online` and `updates`):

```yaml
prism:
  # Enter your Prism API address, for example https://prism.fascinated.cc/api.
  url: https://prism.fascinated.cc/api
  # Enter a secret key for your project. Keep it private.
  api-key: ''

server:
  # Choose a name to show in Prism. You can rename this server at any time.
  name: ''
  # Leave this ID alone. Do not copy it to another server. Delete this line to get a new ID.
  id: 01a28514-ead4-744a-9805-5aec00502cd8

geo:
  # Estimate each player's country on entry. Set to false to turn this off.
  enabled: true

# Player activity and reconnects. Changes take effect after a restart.
sessions:
  # Count a reconnect to this server within 0s to 5m as the same visit. Time offline is excluded.
  rejoin-grace: 1m
  # Stop counting active time after 10s to 30m without movement.
  afk-timeout: 1m
  # Count controls and interactions while standing still.
  count-input: false

# Turn off a reading to stop sending it. Choose intervals from 1s to 5m unless noted.
collectors:
  # Players on this server.
  online:
    # Set to false to stop sending this reading.
    enabled: true
    # How often this reading is sent.
    interval: 1s
  # Server tick performance, or sampled regional tick performance on Folia.
  ticks:
    # Set to false to stop sending this reading.
    enabled: true
    # How often this reading is sent.
    interval: 1s
  # Memory used by the server.
  memory:
    # Set to false to stop sending this reading.
    enabled: true
    # How often this reading is sent.
    interval: 1s
  # Garbage collections and their pause time, per JVM collector.
  gc:
    # Set to false to stop sending this reading.
    enabled: true
    # How often this reading is sent.
    interval: 15s
  # Loaded chunks and entities in each world.
  worlds:
    # Set to false to stop sending this reading.
    enabled: true
    # How often this reading is sent.
    interval: 30s
  # Loaded mobs by type.
  mobs:
    # Set to false to stop sending this reading.
    enabled: true
    # How often this reading is sent.
    interval: 30s
    # Show 1 to 256 types. The rest appear as other.
    max-types: 64
  # World size on disk.
  world-size:
    # Set to false to stop sending this reading.
    enabled: true
    # How often this reading is sent. Choose 5m to 60m.
    interval: 30m

# Check for and download new Prism plugin versions. They apply on the next restart.
updates:
  # Download new Prism versions and apply them on the next restart. Set to false to turn this off. Changes take effect after a restart.
  enabled: true
  # How often to check for a new Prism version. Choose 15m to 1440m.
  check-interval: 360m
```

Each check asks `prism.url` for the signed release and only accepts a jar whose signature and SHA-256 match it. How an update applies depends on the server:

- **Paper and Folia:** the verified jar goes into the server's `plugins/update` folder, and Paper swaps it in on the next start. Paper only does this for the jar it loads from `plugins/`; a copy it made in `plugins/.paper-remapped` is refused with a console warning.
- **Velocity and BungeeCord:** a running proxy cannot replace its own jar. Prism copies the verified jar beside it and swaps the copy in while the proxy shuts down, so the next start runs the new version. If the swap fails (for example, Windows keeps the jar locked), the console warning names the copied file: copy it over the Prism jar by hand before the next start.

Prism never restarts the server itself. Until the restart, the status command shows `Update: ready vX`, and the console logs the downloaded version once (`/prism status` on Paper, `/prismv status` on Velocity, `/prismb status` on BungeeCord).

The `server.id` line is written on first start and is unique to that installation. Never copy it to another server; delete the line and restart to get a new ID.

### Cloned configuration

Copying a whole `plugins/Prism` folder to a second server copies its `server.id` too, and both installations would write into the same Prism server. Prism notices this once both are running: one of them is refused at registration, stops sending and reports that its server ID is in use. This can take up to five minutes. Delete the `server.id` line on the copy and restart it or run `/prism reload` (`/prismv reload` on Velocity, `/prismb reload` on BungeeCord), and it gets a fresh ID. Renaming a server does not change its ID. If the refused server is the original, restart it after fixing the copy.

## Bedrock players

The server that reports a player's entry sends `platform` on `network.join`: `bedrock` when a Bedrock bridge says the player is on Bedrock, otherwise `java`. The player's runtime UUID stays the actor ID, so accounts are never linked. The bridge is chosen once at startup from the plugins installed on the entry owner:

- Floodgate installed: Floodgate decides.
- Floodgate absent and Geyser installed locally (`Geyser-Spigot` on Paper, `geyser` on Velocity, `Geyser-BungeeCord` on BungeeCord): Geyser decides.
- Neither installed: every player is `java`.

Install Floodgate on the entry owner to count Bedrock players. The owner is the proxy in front of the network, or a Paper server that accepts players directly. Backends behind a proxy never classify, because the proxy sends their entries.

Coverage limit: a standalone or remote Geyser without Floodgate cannot be told apart from Java from the local server, because its players authenticate as Java accounts. They are reported as `java`. If a bridge lookup fails, the entry is sent without `platform` and the other entry facts are unchanged.

## Votes

Paper and Folia record votes that [NuVotifier](https://github.com/NuVotifier/NuVotifier) receives. Install NuVotifier (its plugin name is `Votifier`) on the Paper server that should record them; there is no Prism setting for it. Without it, vote tracking stays idle and `/prism status` says so. Velocity and BungeeCord do not record votes.

Each vote becomes a `player.vote` event for the player it names, tagged with the vote site's name. You do not need to set the site up first: its first vote adds it in Prism, with this server as its reporter. Votes are discarded while the site is disabled or removed, or when they come from a server other than its reporter. Site names match exactly, including letter case, so `testsite` and `TestSite` are two sites; if you add a site yourself, type the name as the vote list sends it. Only the site name and the voting player's name are read; the voter's address is never read or sent.

A vote is matched only to a player who is online or already cached by this server, and the name must match exactly, including letter case. Other votes are skipped and counted in `/prism status`. Prism does not deduplicate votes, because NuVotifier gives no unique vote ID: a vote site that repeats a callback is recorded again.

## Link a server

Create a secret key in the project's settings under API keys (it starts with `prism_sk_`; public `prism_pk_` keys are refused). Then run this from the console, or as an admin in game:

```
/prism link <api_key>
```

On Velocity, use `/prismv link <api_key>`. On BungeeCord, use `/prismb link <api_key>`. Prism saves the key to `config.yml`, applies it without a restart and reports whether Prism accepted the server. If Prism refuses it, the key stays saved and the reply names the problem; fix that (for example the URL in `config.yml`) and run `reload`, or link again. Chat commands can be logged by the server, so use the console to keep the key private.

## Commands and admin notices

- `/prism status` on Paper, or `/prismv status` on Velocity, shows the version, the server name, the connection state, the last success and error, event and metric counts, queued, in-flight and dropped items, tracked players, vote counts, collector readings, and every current problem.
- `/prism reload` on Paper, `/prismv reload` on Velocity or `/prismb reload` on BungeeCord (console or `prism.admin`), reads `config.yml` again. Changing the key or URL opens a new connection and abandons anything still queued on the old one, which is counted in the status. Online players stay tracked and no quit or join is sent. If the new key or URL points to another project, the old one ends their sessions as idle and the new one starts them at their next heartbeat.
- Admins see the one problem that needs action when they join. On Paper, admins already online are told about a proxy link problem as soon as it appears. The console reports a problem when it appears and again every five minutes while it lasts, and says when delivery recovers.

Commands and notices work even while sending is off, so a broken setting can always be found and fixed in place.

## Dependency locks

Each module keeps a `gradle.lockfile`. Refresh them after changing a dependency with:

```bash
./gradlew build --write-locks
```
