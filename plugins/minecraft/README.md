# Prism Minecraft plugins

One Gradle build for the Paper/Folia and Velocity plugins. Run every task from this directory:

```bash
./gradlew build
```

The build produces one shadow jar per server platform: `paper/build/libs/` and `velocity/build/libs/`.

## Modules

- `common` holds everything both platforms share, split into sub-packages under `cc.fascinated.prism.minecraft`: `config` (config.yml model, loading and server id), `platform` (ports the platform adapters implement: log, scheduler, sender), `entry` (join handling and host normalization), `lifecycle` (runtime, activity and backend lifecycle), `command`, `status`, `notice` (admin notices), `destination` (delivery to prism-client) and `support` (test fixtures, test sources only). It depends on `prism-client` and Configurate (`configurate-yaml`, which parses `config.yml`) only. It must not import any Paper, Folia or Velocity class, and `IsolationTest` enforces this.
- `paper` holds the Paper entry point (`PrismPlugin`, at `cc.fascinated.prism.minecraft.paper`) and the Folia-only source set (`src/folia`). Its sub-packages are `listener` (Bukkit event listeners), `entry` (proxy link and entry ownership), `platform` (adapters over the Paper API), `scheduler` (`ServerTasks`, plus `FoliaTasks` in the Folia source set) and `collector` (server readings, plus `FoliaTicks` in the Folia source set). Folia classes are loaded by name through `Class.forName`, so their names are strings in `ServerTasks` and `ServerCollectors`; `FoliaIsolationTest` checks that no Paper class links to them.
- `velocity` holds the Velocity `@Plugin` entry point and the adapters that call the Velocity API.

Each platform jar contains `common` and the private dependencies (`prism-client`, Jackson and Configurate), relocated under `cc.fascinated.prism.minecraft.libs`. The server APIs are compile-only and never shipped.

The composite build includes `../../clients/java`, so `prism-client` always comes from this repository's Java client.

## Local test server

Run a Paper or Velocity server by hand against the built jars. The `test-server/` directory is git-ignored (see the repository `.gitignore`):

```bash
./gradlew build
mkdir -p test-server/paper/plugins
cp paper/build/libs/paper-0.1.0-all.jar test-server/paper/plugins/
```

Place a Paper server jar in `test-server/paper/` and start it there with `java -jar paper.jar nogui`. Velocity works the same way with `test-server/velocity/plugins/` and `velocity-0.1.0-all.jar`. Delete a server's `logs/` and world folders to reset it.

## Configuration

Both jars ship a `config.yml` with Prism, server, geography, session and collector settings. Enter your project key and a server name before first use. Update `prism.url` if you run your own Prism instance.

Velocity reports network joins and proxy online counts. Its config accepts rejoin grace and online collection settings. Paper also accepts activity and server performance settings. Paper reports network joins automatically when both proxy forwarding flags are disabled. If a flag cannot be read and neither confirms forwarding, `/prism status` and the admin notice explain which settings to check.

Example: one Velocity proxy in front of two independent Paper backends, all in one Prism project. Each installation has its own `server.name` and generates its own `server.id` on first start:

```yaml
# velocity/plugins/prism/config.yml (proxy)
prism:
  url: "https://prism.fascinated.cc/api"
  api-key: "<project secret key>"

server:
  name: "Proxy"

geo:
  enabled: true
```

```yaml
# paper/plugins/prism/config.yml (backend "survival")
prism:
  url: "https://prism.fascinated.cc/api"
  api-key: "<project secret key>"

server:
  name: "Survival"

geo:
  enabled: true
```

```yaml
# paper/plugins/prism/config.yml (backend "skyblock", a second installation)
prism:
  url: "https://prism.fascinated.cc/api"
  api-key: "<project secret key>"

server:
  name: "Skyblock"

geo:
  enabled: true
```

The `server.id` line is absent from every example. The first start adds a fresh ID under the comment, so no ID is ever copied between installations.

### Cloned configuration

Copying a whole `plugins/prism` folder to a second server copies its `server.id` too. Two installations with one ID write into the same Prism server record, so their events and metrics merge and one of them is rejected at registration. Delete the `server.id` line on the copy (or give it a new server name) and restart or run `/prism reload` (`/prismv reload` on Velocity): the copy gets a fresh ID. Never keep one ID on two installations.

## Bedrock players

The server that reports a player's entry sends `platform` on `network.join`: `bedrock` when a Bedrock bridge says the player is on Bedrock, otherwise `java`. The player's runtime UUID stays the actor ID, so accounts are never linked. The bridge is chosen once at startup from the plugins installed on the entry owner:

- Floodgate installed: Floodgate decides.
- Floodgate absent and Geyser installed locally (`Geyser-Spigot` on Paper, `geyser` on Velocity): Geyser decides.
- Neither installed: every player is `java`.

Install Floodgate on the entry owner to count Bedrock players. The owner is the proxy in front of the network, or a Paper server that accepts players directly. Backends behind a proxy never classify, because the proxy sends their entries.

Coverage limit: a standalone or remote Geyser without Floodgate cannot be told apart from Java from the local server, because its players authenticate as Java accounts. They are reported as `java`. If a bridge lookup fails, the entry is sent without `platform` and the other entry facts are unchanged.

## Commands and admin notices

- `/prism status` on Paper (also `/prism info`), or `/prismv status` on Velocity (also `/prismv info`), shows the version, the server name, the connection state, the last success and error, event and metric counts, queued, in-flight and dropped items, tracked players and collector readings, and every current problem.
- `/prism reload` on Paper, or `/prismv reload` on Velocity (console or `prism.admin`), reads `config.yml` again. Changing the key or URL opens a new connection and abandons anything still queued on the old one, which is counted in the status.
- Admins see the one problem that needs action when they join. The console reports a problem when it appears and again every five minutes while it lasts, and says when delivery recovers.

Commands and notices work even while sending is off, so a broken setting can always be found and fixed in place.

## Dependency locks

Each module keeps a `gradle.lockfile`. Refresh them after changing a dependency with:

```bash
./gradlew build --write-locks
```
