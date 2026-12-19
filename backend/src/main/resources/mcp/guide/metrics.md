# Metrics

Metrics are numbers a service reports about itself on a schedule: request counts, queue sizes, latencies. They are separate from events. Query them with `source: "metrics"` and a `metric` name instead of `event_name`.

## Kinds

| Kind | What it is | Reads as |
|---|---|---|
| `counter` | How much happened since the last report (a delta, never a running total). | `sum`, `rate` (also `avg`, `min`, `max`, `latest` of the per-report deltas) |
| `gauge` | A level at the moment of the report, such as memory in use or queue size. | `latest`, `avg`, `min`, `max` |
| `histogram` | The spread of many observations, such as request durations, kept as buckets. | `p50`, `p90`, `p95`, `p99`, `avg`, `min`, `max`, `sum`, `rate` |

`list_metrics` returns the kind of every metric. An aggregation the kind cannot do is rejected with `aggregation_not_supported_for_kind` and the message lists the valid ones.

- `sum` of a counter adds the deltas, so it is the number of things that happened in the bucket. A report covers the time since the previous one, and its delta is shared across the buckets that time overlaps, so a bucket narrower than the reporting interval still shows the true value. `rate` divides that by the time the reports cover in the bucket, in the `per` unit (`1s`, `1m`, `1h`, `1d`). The result is units per time, for example bytes per second or events per minute. The display format never converts between per-second and per-minute, so match it to `per`.
- `latest` of a gauge is the newest report in the bucket; `avg`, `min` and `max` read the reports in the bucket. A bucket with no reports has no value (a gap). Do not `sum` a gauge: it adds levels together.
- Histogram percentiles are computed from merged buckets, so they stay correct across clients, series and buckets. They are accurate to about 1% of the value. `sum` is the sum of all observations and `rate` the observation count per `per` unit.

## Query fields

A metrics query uses `metric` (from `list_metrics`) and `aggregation`, plus `group_by`, `filters`, `interval`, `min_interval` and `per` like events. `group_by` and `filters[].property` name label keys from `list_metric_labels`; filter operators are the same as for properties. It cannot use `event_name`, `cohort`, `inner`, `unique`, `unique_actors` or `share_of_cohort`. The `metrics` form works: without `interval`, one row per group over the whole range (a table of routes with a request count and a p95); with `interval` on a time series, one series per metric key, such as p50, p95 and p99 of a latency histogram in one chart.

Prism reads the coarsest stored resolution that fits the bucket width, so long ranges stay fast. Metric points arrive every few seconds to a minute: set `min_interval` (for example `1m`) so `auto` does not choose buckets narrower than the reports.

## Labels, cardinality and overflow

A series is one metric with one set of label values. Every distinct combination is a new series, and the project has limits per metric and in total. Past the limit new combinations are folded into one series labelled `__overflow__` = `true`: totals stay right but the combinations cannot be told apart. `list_metrics` shows `overflowing`, and `get_metric_cardinality` shows the series counts against the limits and when each metric started to overflow. Group by `__overflow__` to see how much traffic fell into it. The fix is in the instrumented code: remove labels with many values (ids, full urls). See instrumenting.

Some labels take registered values only, depending on the project type (for Minecraft, `server` takes the id of a registered server). A point whose value is not registered, or is archived, is rejected with `unregistered_managed_value` and the rest of the batch is still accepted. A point for a deleted server is rejected with `server_deleted`. A point with a managed label that would start a new series past the limit is rejected with `managed_series_limit` instead of folding into `__overflow__`, so it never hides inside the overflow series. Register the value before sending points for it, and check `rejected_metrics` in the reply for the index and code of each refused point. In a Minecraft project, `list_servers` gives the exact ids of the active servers to filter the `server` label by; an archived server's id is not listed.

Discovery tools: `list_metrics`, `list_metric_labels`, `list_label_values`, `list_metric_series` and `get_metric_cardinality`.

## Recipes

Request rate per second by route, from a counter `http_requests` with labels `route` and `status`:

```json panel
{
	"id": "request_rate",
	"title": "Requests per second",
	"type": "timeseries",
	"grid": { "x": 0, "y": 0, "w": 12, "h": 8 },
	"query": {
		"source": "metrics",
		"metric": "http_requests",
		"aggregation": "rate",
		"per": "1s",
		"group_by": ["route"],
		"interval": "auto",
		"min_interval": "1m"
	},
	"display": { "format": "requests_per_second" }
}
```

Latency distribution over time, as a heatmap of the histogram `http_latency_ms`:

```json panel
{
	"id": "latency_distribution",
	"title": "Latency distribution",
	"type": "heatmap",
	"grid": { "x": 0, "y": 0, "w": 12, "h": 8 },
	"query": {
		"source": "metrics",
		"metric": "http_latency_ms",
		"value_buckets": 40,
		"interval": "auto",
		"min_interval": "1m"
	},
	"display": { "format": "milliseconds", "color_scale": "blue" }
}
```

p95 latency by route, from a histogram `http_latency_ms`:

```json panel
{
	"id": "latency_p95",
	"title": "p95 latency by route",
	"type": "timeseries",
	"grid": { "x": 12, "y": 0, "w": 12, "h": 8 },
	"query": {
		"source": "metrics",
		"metric": "http_latency_ms",
		"aggregation": "p95",
		"group_by": ["route"],
		"interval": "auto",
		"min_interval": "1m"
	}
}
```

The newest value of a gauge as a stat:

```json panel
{
	"id": "memory_now",
	"title": "Memory",
	"type": "stat",
	"grid": { "x": 0, "y": 8, "w": 6, "h": 4 },
	"query": {
		"source": "metrics",
		"metric": "memory_bytes",
		"aggregation": "latest",
		"interval": "auto",
		"min_interval": "1m"
	},
	"display": { "format": "bytes" }
}
```

A counter as a count per minute (a rate with `per` of `1m`), only for failed requests:

```json panel
{
	"id": "errors_per_minute",
	"title": "Errors per minute",
	"type": "timeseries",
	"grid": { "x": 0, "y": 12, "w": 12, "h": 8 },
	"query": {
		"source": "metrics",
		"metric": "http_requests",
		"aggregation": "rate",
		"per": "1m",
		"filters": [{ "property": "status", "op": "eq", "value": "500" }],
		"interval": "auto",
		"min_interval": "1m"
	}
}
```

An error ratio (errors divided by requests) is not supported: a query reads one metric and cannot divide two. Show the two rates in separate panels, or have the service report a gauge of the ratio.
