# Prism Java client

Java client for sending events to a Prism server. Points are queued and sent in the background.

## Install

Gradle:

```kotlin
repositories {
	maven("https://maven.fascinated.cc/releases")
}

dependencies {
	implementation("cc.fascinated.prism:prism-client:0.4.0")
}
```

Maven:

```xml
<repositories>
	<repository>
		<id>fascinated</id>
		<url>https://maven.fascinated.cc/releases</url>
	</repository>
</repositories>

<dependency>
	<groupId>cc.fascinated.prism</groupId>
	<artifactId>prism-client</artifactId>
	<version>0.4.0</version>
</dependency>
```

## Usage

```java
try (PrismClient prismClient = new PrismClient("https://prism.example.com/api", "api key")) {
	prismClient.queuePoint(new Point("name", 1.5, Map.of("property1", "value1")));
}
```

## Actors

An event can belong to one actor, given as a kind (`player`, `server`, ...) and an id within that kind.
Both are sent together or not at all; the kind must be enabled for the project.

```java
prismClient.queuePoint(new Point("kill", 1.0, Map.of("weapon", "bow")).withActor(new Actor("player", playerUuid)));
```

`Actor` rejects an invalid kind (lowercase letter first, then lowercase letters, digits and `_`, at most 32
characters) and an id that is blank or longer than 1024 characters.

Traits describe an actor. `traits` sends a full snapshot that replaces every trait the server holds for that
actor, so send every trait the actor has each time:

```java
prismClient.traits(new Actor("player", playerUuid), Map.of("rank", "gold", "region", "eu"));
```

## Server registration

`registerServer` tells Prism about this server's name, software and plugin version. It is a single request
without retries, and its future completes with `Registered` or `Failed`; it never throws.
Each registration also carries an ID picked per process, so two installations sharing one server ID are detected and
one is refused with `server_id_conflict`.

```java
ServerIdentity identity = ServerIdentity.generate(); // store it and reuse it on every start
prismClient.registerServer(new ServerRegistration(identity, "lobby-1", "paper", "1.0.0", "1.21", null));
```

A backend behind a proxy passes the proxy's server ID and the backend name the proxy routes it under through
`new ServerRegistration.Proxy(proxyServerId, "lobby-1")` in the last argument; it is null when the server is not
linked to a proxy. Keep the `ServerIdentity` for the life of the server so later registrations update the same server.

## Health

`health()` reports the connection state (`OK`, `UNAUTHORIZED`, `PROJECT_ARCHIVED`,
`UNREACHABLE`, `TEMPORARILY_UNAVAILABLE`, `SERVER_DELETED`, ...), when the state last changed, the last success and error, and
when the next attempt is due. Configuration problems wait 60 seconds before the next attempt, doubling up to
5 minutes; transient problems wait 30 seconds, doubling up to 5 minutes. The wait doubles each time a batch is given up
on, not on every retry within a batch. Pass `healthListener` on the builder
to be told when the state changes.

`SERVER_DELETED` means Prism deleted the server ID. It is final: nothing is retried, registered or sent with that
ID again, queued points are dropped and new points are refused. Continue with a new `ServerIdentity`, which gives a
new server in Prism. `deliveryStats()` gives per-kind counts (events and metrics) for enqueued,
queued, in flight, sent, failed, retried and dropped points.

## Metrics

Counters, gauges and histograms are aggregated in memory and sent as one point per series every
metrics flush interval (default 10 seconds, `metricsFlushInterval` on the builder), and again on
`flush()` and `close()`. Windows with nothing to report send nothing. All instruments are thread safe.

```java
Counter requests = prismClient.counter("http.requests", Map.of("route", "/users"));
requests.add(); // or requests.add(5)

prismClient.gauge("queue.depth", Map.of("pool", "main")).set(42);

Histogram latency = prismClient.histogram("http.latency_ms", Map.of("route", "/users"));
latency.record(12.5);
try (Histogram.Timer timer = latency.startTimer()) { // records milliseconds when closed
	loadUser();
}
latency.time(() -> loadUser());
User user = latency.timeResult(() -> loadUser());
```

- `counter`, `gauge` and `histogram` (with or without labels) return the same instrument for the
  same name and labels, so they can be called on every request.
- A counter sends its increase since the last flush; a gauge sends its last value every window once
  it has been set; a histogram sends its observations in buckets (1.02 growth, at most 512 per
  point, values of zero or below are counted separately).
- Names use letters, digits, `_` and `.`, not starting with a digit, at most 128 characters. At most
  16 labels, keys up to 128 and values up to 256 characters. Invalid names, labels and values (a
  negative counter amount, `NaN`) are dropped and reported once to the error listener as
  `INVALID_METRIC`; nothing throws.
- At most `maxSeriesPerMetric` (default 1000) label sets per metric. Further ones are merged into
  the labels `{"__overflow__": "true"}` and the error listener gets `METRIC_SERIES_OVERFLOW` once per metric.
- Metric points use the same queue, batches, retries and `maxQueueSize` as events.
- Series limits also count the label sets of collector gauges in each window: at most 20000 per project. Excess
  label sets are dropped and reported to the error listener as `METRIC_SERIES_OVERFLOW`.

## Default labels

`defaultLabels` on the builder adds labels to every metric series, for example the server an instance runs on.
A call cannot change their value: a different value given for the same key is ignored with a warning. The key
`__overflow__` is reserved for the server and rejected on the builder and on calls. At most 16 labels per series,
counting the default ones.

```java
PrismClient prismClient = PrismClient.builder()
	.baseUrl("https://prism.example.com/api")
	.apiKey("api key")
	.defaultLabels(Map.of("server", serverId))
	.build();
```

## Collectors

A collector reads a value that is not cheap to read on the caller's thread, such as the JVM heap, and publishes it as
gauges, counters and histograms through a `MetricSink`. `collectors()` runs it on a timer: each round reads the snapshot
on a worker thread, and a round still in flight skips its next ticks. A round that exceeds its timeout is reported as
failed, and its snapshot is discarded when it arrives late. A failing collector does not affect the others.

```java
prismClient.collectors().register("heap", new HeapCollector("jvm.heap_used_bytes"),
	new CollectorOptions(true, Duration.ofSeconds(10), Duration.ofSeconds(5), 100));

for (CollectorStatus status : prismClient.collectors().statuses()) {
	// name, enabled, lastSuccessAt, lastFailureAt and a short lastFailure
}
```

Each successful round publishes its measurements once, with the time of the measurement. A gauge from a collector is
not repeated when the next window has nothing new. A gauge label set that a collector published in the previous round
but not in this one reads 0 once, so a collector does not need to publish zeros for series that went away. Counter
increases and histogram observations go to the same instruments as `counter()` and `histogram()`, so they are sent
with the next window. `CollectorOptions` takes an interval and a timeout of 1 millisecond to
1 hour, and a series cap of 1 to 1000 measurements per round.

## Player lifecycle

`lifecycle` reports one kind of actor, for example the players of a server. `LifecycleOptions.backend` sends
`player.join`, `player.heartbeat` and `player.quit` with activity; `LifecycleOptions.network` sends the
`network.*` events of a proxy's players, presence only. Every event carries `player_name` and the protected context
(for example `server`), which a call cannot override.

```java
ActivitySource activity = new IdleActivitySource(Duration.ofSeconds(60));
ActorLifecycle players = prismClient.lifecycle(LifecycleOptions.backend(Map.of("server", serverId)), activity);

Actor player = new Actor("player", playerUuid);
players.join(player, Map.of("player_name", "Steve")); // a join with a ClientIp is for network joins only
((IdleActivitySource) activity).markActive(player);   // on every player input
players.quit(player, "left");
```

`withHeartbeatProperties` adds per-player facts, such as a ping, to each normal heartbeat. Joins and quits never carry
them, and the lifecycle drops reserved keys (`window_ms`, `active_ms`, `player_name`, `reason`, `rejoin_grace_ms`) and
invalid values, so a bad reading cannot stop the heartbeat timer.

- The heartbeat runs on its own every 30 seconds by default; the lifecycle reads the activity since the previous heartbeat from its source.
- `join` returns false when the player is already joined or the queue refused the event; `quit` returns false when the player is not joined.
- `rejoinGrace` (0 to 5 minutes, default 60 seconds) is sent with each join as `rejoin_grace_ms`.
- Calling `close()` on the lifecycle, or `close()` on the client, quits every joined player with the reason `shutdown`.
- Active time is windowed at 5 minutes: longer stretches send several windows.

## Closing

`close()` stops accepting points, sends what is queued and waits at most `closeTimeout`; anything left is
counted as dropped. A batch kept after an outage (see Outages) is sent in the same way. `closeAsync()` does the same without blocking, and returns the same future on every call.

If the connection is already failing when close starts (Prism unreachable, or answering 503 or 429), close makes one
last send without retries. If that send fails, the rest of the queue is dropped at once instead of waiting out
`closeTimeout`. If it succeeds, the queue drains as usual. A failure that starts after a close began on a working
connection is retried within `closeTimeout`.

## Outages

When a batch keeps failing with a temporary problem (unreachable, 503, 429), the client retries it `maxRetries`
times. If it still fails, the client keeps that one batch and sends it again with the same batch ID once the wait in
`health()` has passed, before any other points. The kept batch gets a single attempt each time it is sent again. Points
stay queued and are not reported as lost, so a server that already stored the batch will not count it twice.
`flush()` returns when a batch is kept, rather than waiting for the outage to end.

While the queue is full during an outage, the client does not wait for the `health()` wait: it tries once straight away
and then at most once every two seconds, because a kept batch frees no queue space. The kept batch itself sits outside
`maxQueueSize`, like the batch in flight, so the client holds at most one batch more than `maxQueueSize`.

A temporary outage drops points only when the queue is full or the client closes during it; a rejected batch or a
configuration problem still drops its points at once, as before.

## Publishing

Releases are immutable, so the client is only published from a tag.

1. Bump `version` in `build.gradle.kts` and commit it.
2. Push the tag `java-client-v<version>` (for example `java-client-v0.4.0`). The tag must match `version` or the workflow fails.

The `Java client` workflow needs the repository secrets `MAVEN_USERNAME` and `MAVEN_PASSWORD`.
