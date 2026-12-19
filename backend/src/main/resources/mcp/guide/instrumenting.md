# Instrumenting a service

Services report metrics with the Prism Java or TypeScript client. The client keeps counters, gauges and histograms in memory and sends one point per series every flush interval (10 seconds by default), so recording is cheap enough for every request. Read metrics first for what the kinds mean.

## TypeScript

```ts
const requests = prism.counter("http_requests", { route: "/users", status: "200" })
requests.add() // or requests.add(5)

prism.gauge("queue_depth", { pool: "main" }).set(42)

const latency = prism.histogram("http_latency_ms", { route: "/users" })
latency.record(12.5)
const user = await latency.time(() => loadUser()) // times sync or async work
const stop = latency.startTimer() // records milliseconds when called
stop()
```

Set `metricsFlushIntervalMs` and `maxSeriesPerMetric` in the client options. Call `await prism.close()` before the process exits so the last window is sent.

Points and traits of an actor in TypeScript:

```ts
import { Actor } from "prism-analytics-client"

const player = new Actor("player", playerUuid)
prism.queuePoint({ name: "player.join", actor: player })
prism.traits(player, { rank: "gold", region: "eu" })
```

### Web visits in the browser

`startBrowser` from the TypeScript client tracks a website visitor in the current tab. Use a PUBLIC key whose allowed origins include the site, and call it once per page:

```ts
const tracker = await startBrowser({ baseUrl, apiKey: webKey, namespace: "shop" })
tracker.pageView(location.pathname, { utmSource })
```

- A page view carries the visible path only. The query string and fragment are cut before anything is stored, and `utmSource` is sent only when the page passes it.
- A visit open in several tabs counts once: only the visible tab that is not idle sends heartbeats. Idle is set by the `idleMs` option, and the next user interaction resumes the heartbeats.
- Tracking needs localStorage, Web Locks and secure-origin `crypto.randomUUID`. Without them `startBrowser` rejects and tracks nothing.
- `optOut()` stops tracking in every open tab of the site and drops queued points; `optIn()` starts again with a new identifier. Call `stop()` when the page no longer tracks.
- Lifecycle and consent details are in the client's README.

## Java

```java
Counter requests = prismClient.counter("http_requests", Map.of("route", "/users", "status", "200"));
requests.add(); // or requests.add(5)

prismClient.gauge("queue_depth", Map.of("pool", "main")).set(42);

Histogram latency = prismClient.histogram("http_latency_ms", Map.of("route", "/users"));
latency.record(12.5);
try (Histogram.Timer timer = latency.startTimer()) { // records milliseconds when closed
	loadUser();
}
User user = latency.timeResult(() -> loadUser());
```

Set `metricsFlushInterval` on the builder, and call `close()` on shutdown.

Labels that every series of the service needs, such as the server's id, go in `defaultLabels(Map)` on the builder. A call cannot change their value.

A value read on a timer, such as the used heap, is published by a collector: `prismClient.collectors().register("heap", new HeapCollector("jvm.heap_used_bytes"), CollectorOptions.defaults())`. Each round reads the value on a worker thread, with a timeout, and sends one gauge per successful round. Write your own collector by implementing `Collector<T>` and reporting to the `MetricSink`: `gauge(name, labels, value)` for a level, `counter(name, labels, delta)` for a count, `histogram(name, labels, value)` for a distribution. When a collector stops reporting a gauge's label set, Prism records one 0 for it, so the line drops to zero instead of ending. Counters and histograms are not tracked this way.

An event for an actor is sent with `withActor(new Actor(kind, id))` on the point (`actor: new Actor(kind, id)` in TypeScript), and a trait snapshot with `traits(actor, traits)` in both clients.

Players of a server are reported with a lifecycle: `prismClient.lifecycle(LifecycleOptions.backend(Map.of("server", serverId)), activitySource)`. Call `join(actor, Map.of("player_name", name))` when a player joins, `quit(actor, reason)` when they leave, and close the lifecycle on shutdown. The lifecycle sends heartbeats itself. `IdleActivitySource.markActive(actor)` on every player input gives it the active time; a proxy's players use `LifecycleOptions.network(...)`, which sends presence only.

## Which kind

- Count things that happen with a counter: requests, errors, jobs done. Add the amount, never a running total; a negative amount is dropped.
- Report levels with a gauge: queue size, connections, memory. It sends its last value every window once set.
- Measure durations and sizes with a histogram, so p50, p95 and p99 work across instances. Record milliseconds or bytes and put the unit in the name.

## Names and labels

- Use `snake_case` names with the unit last: `http_requests`, `http_latency_ms`, `memory_bytes`. Names use letters, digits, `_` and `.`, not starting with a digit, at most 128 characters. Pick one style and keep it, so dashboards and queries stay predictable.
- Label by values with a small fixed set: a route template (`/users/:id`, not `/users/42`), a status class or code, a region, a job name. At most 16 labels per point.
- Never label by ids, user names, full urls, query strings, error messages or timestamps. Each new value is a new series, and past the series cap new combinations can no longer be told apart: the Java client folds them into `__overflow__`, the TypeScript client drops them and reports `metric_series_overflow`. The label `__overflow__` is reserved for the server. If you need a per-user number, send an event instead.
- The cap is `maxSeriesPerMetric` in the client (default 1000) and a per-metric and per-project limit in Prism. `get_metric_cardinality` shows how close a project is.

## Actors

An event that belongs to an actor sends `actor_kind` and `actor_id` together, or neither. `actor_kind` is the kind the project has enabled, `actor_id` is that actor's id within the kind and is case-sensitive. An event with neither is unattributed and still counts in every metric that does not need an actor.

- The API key must be allowed to send that kind. A PUBLIC key from a browser can only send kinds that accept public keys.
- Each kind's rules name the properties an event of that kind must carry, with their formats. An event that misses one is rejected with `invalid_actor_context`.
- A kind names the events that count as its activity. Other events of the kind are context only.
- Leave both fields out for an unattributed event. `null` is rejected.
- A player's address for a `network.join` event goes with `queueWithClientIp(point, new ClientIp(address))` and is sent by a SECRET key only. The server reads it once for the country and never stores or returns it. Other events do not take an address.

### Trait snapshots

Send `prism.actor_traits` with the actor's pair and a `trait_revision` (a UUIDv7). Both clients add the revision for you, so use `traits(actor, traits)` rather than building the event by hand. Each snapshot replaces the whole profile, it is not a patch: send every trait the actor has on each snapshot, and a trait left out of the newest snapshot is gone from the profile. The profile is the latest snapshot by event time, then by revision, and it is kept until a newer snapshot replaces it; it is not subject to retention. Partition keys of the kind are not traits and are left out of the profile.

## Registering a Minecraft server

- Send `PUT /api/v1/servers/{id}/registration` with the project's secret key as a bearer token. `{id}` is a UUIDv7 that stays the same for the server's life.
- The body has `name`, `software` (`paper`, `folia`, `velocity` or `bungeecord`), `plugin_version`, and `game_version` for backends. A backend that sits behind a proxy also sends `proxy`: `{"id": "<proxy server id>", "backend": "<name in the proxy config>"}`.
- Register at startup, after a reload, after a name change, and about every five minutes. A registration of an archived server is refused until it is restored. `list_servers` returns the active servers of a Minecraft project with their ids, for filters and variables on the server label.
- A deleted server's registration and events are refused with the code `server_deleted`, and its id is never accepted again. The Minecraft plugin then stops registering and sending with that id and shows the deletion in its status. To add the server again as a new server, remove its `server.id` line from the plugin config and reload; the plugin generates a new id.

### Bedrock players

The entry owner sends `platform` on `network.join`: `bedrock` when Floodgate, or Geyser when Floodgate is absent, says the player is on Bedrock, otherwise `java`. The owner is the proxy in front of the network, or a Paper server that accepts players directly; backends behind a proxy never send it. Install Floodgate on the entry owner to count Bedrock players. A standalone or remote Geyser without Floodgate reports its players as `java`, because their accounts authenticate as Java. If a lookup fails, the entry has no `platform`.

The entry owner may send `join_host` on `network.join`, the host the player connected to. Prism records it only when the host is on the project's join domain list (Domains settings). Any other host, or none, leaves `join_host` off that event, and the join still counts. Hosts are never added from traffic, so a host must be listed before its joins can appear under Domains or in `list_property_values`.

### Votes

A vote list's vote is sent as `player.vote` on the backend layer with `site` (the name the list reports) and `server` (the reporting server). When the project has no vote site with that name yet, Prism adds it with the site name as its label, enabled, and that server as its reporter. After that, a vote is accepted only when the site is enabled and reported by that server: `unregistered_managed_value` for a disabled or removed site, `managed_value_owner_mismatch` for a server that is not the site's reporter. A removed site is not added again by votes. Votes never count as joins or activity.

## After the first flush

Wait one flush interval plus up to 15 seconds for the server to show new points, then `list_metrics` to confirm the metric and its kind, `list_metric_labels` to confirm the labels, and build panels from the metrics guide topic.

## Minecraft plugins

A Minecraft server does not need custom code: the Prism plugin ships as two jars built from `plugins/minecraft`, one for Paper and Folia and one for each proxy: Velocity and BungeeCord. The Paper jar reports the server's own players and performance, and a proxy jar reports network joins, switches and quits. Use the `player` and `network` event names from the Minecraft project type when you build panels on them.
