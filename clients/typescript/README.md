# prism-analytics-client

Ingest-only TypeScript client for Prism. Works in Node, Bun and browsers (it uses the global `fetch`).

```ts
import { PrismClient } from "prism-analytics-client"

const prism = new PrismClient("https://prism.example.com/api", "api key")

prism.queuePoint({ name: "page_view", value: 1, properties: { plan: "pro" } })

await prism.close()
```

`queuePoint` returns immediately and never throws because of the network or the client state. It
returns `true` when the point was queued and `false` when it was not (queue full, client closed, or
too many properties once the defaults are added); `onError` gets the reason. Points are sent in
batches every 5 seconds or as soon as 500 are waiting; a batch never exceeds 1 MiB of JSON. Temporary
failures (network errors, `429`, `5xx`) are retried with backoff, and a retry sends the same batch
id. A point with an invalid name, value, actor or properties throws a `TypeError` or `RangeError`
right away, unless `lenient` is on.

## Points

| Field | Meaning |
|---|---|
| `name` | What happened, up to 128 characters |
| `value` | Optional number |
| `properties` | Optional flat object: string (up to 1024 characters), number or boolean values, up to 64 entries; keys use letters, digits and underscores and do not start with a digit |
| `actor` | Optional `Actor`, see below. Leave it out for a point that belongs to no actor |

The time of a point is taken when it is queued.

## Actors and traits

An `Actor` is the kind of actor the project has enabled and the actor's id within that kind. The
kind is lowercase, starts with a letter and has at most 32 characters; the id is not blank, at most
1024 characters and case-sensitive. Both are checked when the `Actor` is made and it is frozen after
that. Ids are never cut or changed.

```ts
import { Actor } from "prism-analytics-client"

const player = new Actor("player", "7f3c2a1e-9b4d-4c8a-8e5f-1a2b3c4d5e6f")
prism.queuePoint({ name: "player.join", actor: player })
```

`traits(actor, snapshot)` queues a full snapshot of the actor's traits as `prism.actor_traits`. The
snapshot replaces every trait the server holds for the actor, so pass every trait the actor has each
time: a trait left out is removed. The defaults are merged in like for a point. Each call gets a new
UUIDv7 `trait_revision`, which is kept when the request is retried. The key `trait_revision` is
reserved. Returns `false` when the client is closed or the queue is full.

```ts
prism.traits(player, { rank: "gold", region: "eu" })
```

## Options

```ts
new PrismClient(baseUrl, apiKey, {
	flushInterval: 5000, // ms between sends
	maxBatchSize: 500, // points per request, at most 500
	maxQueueSize: 10_000, // further points are dropped
	requestTimeout: 10_000, // ms per request
	maxRetries: 5,
	initialBackoff: 500, // ms, doubled each retry
	maxBackoff: 30_000, // ms
	closeTimeout: 10_000, // ms `close()` waits
	metricsFlushIntervalMs: 10_000, // ms between metric points
	maxSeriesPerMetric: 1000, // label sets kept per metric; further ones are dropped
	defaultProperties: { server: "eu1" }, // added to every point; the point's own keys win
	lenient: false, // repair point content instead of throwing, see below
	onError: (error) => console.warn(error.message),
})
```

`onError` receives every problem that loses points: `queue_full`, `batch_rejected`,
`retries_exhausted`, `point_rejected` (with `pointName`), `closed`, `queued_after_close` and
`too_many_properties`, plus the warnings `invalid_metric` and `metric_series_overflow`.

`defaultProperties` are checked once when the client is created. A point whose own properties plus
the defaults exceed 64 is not queued.

## Lenient points

For content you do not control, set `lenient: true` or call `lenientPoint(point)` yourself. It never
throws for `value` or `properties`:

- a string property value over 1024 characters is cut to 1024
- a non-finite `value` is dropped
- an invalid `actor` throws; it is never cut or dropped, because that would count the point against
  another actor
- `properties` that is not a flat object is dropped
- a property with an invalid key or a value that is not a string, finite number or boolean is dropped
- only the first 64 valid properties are kept; with `lenient` surplus default properties are dropped
  before any of the point's own

A blank or over-long `name` still throws.

## Metrics

Counters, gauges and histograms are aggregated in memory and sent as one point per series every
`metricsFlushIntervalMs` (default 10 seconds), and again on `flush()` and `close()`. Windows with
nothing to report send nothing.

```ts
const requests = prism.counter("http.requests", { route: "/users" })
requests.add() // or requests.add(5)

prism.gauge("queue.depth", { pool: "main" }).set(42)

const latency = prism.histogram("http.latency_ms", { route: "/users" })
latency.record(12.5)
const stop = latency.startTimer() // records milliseconds when called
stop()
const user = await latency.time(() => loadUser()) // times sync or async work
```

- `counter(name, labels?)`, `gauge(name, labels?)` and `histogram(name, labels?)` return the same
  instrument for the same name and labels, so they can be called on every request.
- A counter sends its increase since the last flush; a gauge sends its last value every window once
  it has been set; a histogram sends its observations in buckets (1.02 growth, at most 512 per
  point, values of zero or below are counted separately).
- Names use letters, digits, `_` and `.`, not starting with a digit, at most 128 characters. At most
  16 labels, keys up to 128 and values up to 256 characters. Invalid names, labels and values
  (a negative counter amount, `NaN`) are dropped and reported once to `onError` as `invalid_metric`;
  nothing throws.
- At most `maxSeriesPerMetric` (default 1000) label sets per metric. Further ones are dropped on the
  client and `onError` gets `metric_series_overflow` once per metric. The label `__overflow__` is
  reserved for the server: a series that uses it is refused with `invalid_metric`.
- Metric points use the same queue, batches, retries and `maxQueueSize` as events.

## Stats

`prism.stats()` returns a frozen snapshot, counted in points: `queued` (waiting now), `sent`
(accepted by the server), `dropped` (never queued), `failed` (queued but lost), `retriedBatches`,
`acceptedMetrics` and `overflowedMetrics` (metric points the server accepted, and those it merged into
its overflow series) and `lastErrorAt` (epoch milliseconds, absent when there was no error).

## Lifecycle

- `await prism.flush()` sends everything queued so far.
- `await prism.close()` flushes, waits up to `closeTimeout`, and stops the timer. Call it before a
  process exits; the timer itself never keeps Node alive.
- In browsers the client flushes when the page is hidden or closed.

## Scripts

`bun test`, `bun run typecheck`, `bun run build` (emits `dist`).
