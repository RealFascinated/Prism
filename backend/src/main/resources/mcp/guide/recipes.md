# Recipes

Each recipe starts with the lookups to make, then gives a complete panel. Replace the event and property names with the ones the project really has, then run `preview_panel`.

## Active sessions over time

Lookups: `list_event_names` for the event that reports the count, then `list_event_properties` with that `eventName` and pick a `number` property.

```json panel
{
	"id": "active_sessions",
	"title": "Active sessions",
	"type": "timeseries",
	"grid": { "x": 0, "y": 0, "w": 12, "h": 8 },
	"query": { "event_name": "session_heartbeat", "aggregation": "max", "property": "active_sessions", "interval": "auto" },
	"display": { "format": "number", "decimals": 0, "series_name": "Sessions" }
}
```

Use `max` or `latest` for a gauge; `sum` would add up repeated reports. `series_name` sets the line's name in the legend and tooltip. Add `"group_by": ["region"]` for a line per region (drop `series_name`; the lines are named by their groups).

## Latency percentiles in one chart

Lookups: `list_event_names` for the event that reports a duration, then `list_event_properties` and pick a `number` property.

```json panel
{
	"id": "latency",
	"title": "Checkout latency",
	"type": "timeseries",
	"grid": { "x": 0, "y": 0, "w": 12, "h": 8 },
	"query": {
		"event_name": "checkout",
		"metrics": [
			{ "key": "p50", "aggregation": "p50", "property": "duration_ms" },
			{ "key": "p95", "aggregation": "p95", "property": "duration_ms" },
			{ "key": "p99", "aggregation": "p99", "property": "duration_ms" },
			{ "key": "max", "aggregation": "max", "property": "duration_ms" }
		],
		"interval": "auto"
	},
	"display": { "format": "duration_ms" }
}
```

Each metric is its own series, named by its `key`. With `"group_by": ["region"]` the series are named by the group and then the key, and the groups with the highest first metric are kept.

## Top N by a property

Lookups: `list_event_properties` for a `string` property to group by, and `list_property_values` to see what it looks like.

```json panel
{
	"id": "top_items",
	"title": "Top items",
	"type": "table",
	"grid": { "x": 0, "y": 0, "w": 12, "h": 8 },
	"query": {
		"event_name": "purchase",
		"group_by": ["item"],
		"metrics": [
			{ "key": "purchases", "aggregation": "count" },
			{ "key": "revenue", "aggregation": "sum", "property": "amount" }
		],
		"order_by": { "by": "revenue", "direction": "desc" },
		"limit": 10
	},
	"display": {
		"columns": {
			"item": { "label": "Item" },
			"revenue": { "label": "Revenue", "format": "currency_usd", "decimals": 2 }
		}
	}
}
```

## Share of a whole (pie)

Lookups: a `string` property with a small number of values (check with `list_property_values`).

```json panel
{
	"id": "events_by_platform",
	"title": "Events by platform",
	"type": "pie",
	"grid": { "x": 0, "y": 0, "w": 8, "h": 8 },
	"query": {
		"group_by": ["platform"],
		"metrics": [{ "key": "value", "aggregation": "count" }],
		"filters": [{ "property": "event_name", "op": "neq", "value": "" }]
	},
	"display": { "donut": true, "legend": "right", "show_values": "percent", "max_slices": 6 }
}
```

A pie needs exactly one `group_by` and exactly one metric. The metric covers the whole time range, so it can be any aggregation.

## Unique actors per property value (pie)

Lookups: the event that marks an actor (`list_event_names`) and a `string` property to split by (`list_event_properties`).

```json panel
{
	"id": "actors_by_version",
	"title": "Actors by version",
	"type": "pie",
	"grid": { "x": 0, "y": 0, "w": 8, "h": 8 },
	"query": {
		"event_name": "user_signup",
		"group_by": ["version"],
		"metrics": [{ "key": "actors", "aggregation": "unique_actors" }],
		"limit": 10
	},
	"display": { "legend": "right", "show_values": "both" }
}
```

An actor who appears in many hours is counted once per version. The slices are not additive when an actor has more than one value, so `Other` (see `max_slices`) can count an actor more than once.

## Conversion: share of a cohort that did something

Lookups: `list_event_names` for the starting event (the cohort) and the goal event.

```json panel
{
	"id": "tutorial_completion",
	"title": "Signed up who finished the tutorial",
	"type": "stat",
	"grid": { "x": 0, "y": 0, "w": 6, "h": 4 },
	"query": {
		"event_name": "tutorial_complete",
		"cohort": { "event_name": "signed_up" },
		"metrics": [{ "key": "share", "aggregation": "share_of_cohort" }]
	},
	"display": {
		"format": "percent",
		"decimals": 1,
		"thresholds": [{ "op": "lt", "value": 50, "color": "red" }, { "op": "gte", "value": 50, "color": "green" }]
	}
}
```

The cohort is the actors who had a `signed_up` event in the time range. `share` is the percentage of them with a `tutorial_complete` event.

## p95 latency per route

Lookups: `list_event_properties` for the event that records the duration (a `number`) and a `string` property for the route.

```json panel
{
	"id": "latency_p95",
	"title": "p95 latency by route",
	"type": "timeseries",
	"grid": { "x": 0, "y": 0, "w": 12, "h": 8 },
	"query": {
		"event_name": "request",
		"aggregation": "p95",
		"property": "duration_ms",
		"group_by": ["route"],
		"interval": "auto"
	},
	"display": { "format": "milliseconds", "y_axis": { "min": 0 } }
}
```

At most {{max_groups}} routes are drawn (the ones with the highest value of the metric; the panel says when groups were left out). Filter to the routes you care about if there are more.

## Events per minute

A rate counts events per time unit. A stat for the whole range uses the table form, which divides by the exact range:

```json panel
{
	"id": "events_per_minute",
	"title": "Events per minute",
	"type": "stat",
	"grid": { "x": 0, "y": 0, "w": 6, "h": 4 },
	"query": {
		"event_name": "purchase",
		"metrics": [{ "key": "per_minute", "aggregation": "rate", "per": "1m" }]
	},
	"display": { "format": "events_per_minute", "decimals": 2 }
}
```

A series shows the rate in each bucket, here split by a property. `min_interval` keeps `auto` from choosing buckets narrower than a minute:

```json panel
{
	"id": "events_per_minute_by_platform",
	"title": "Events per minute by platform",
	"type": "timeseries",
	"grid": { "x": 0, "y": 4, "w": 12, "h": 8 },
	"query": {
		"event_name": "purchase",
		"aggregation": "rate",
		"per": "1m",
		"group_by": ["platform"],
		"interval": "auto",
		"min_interval": "1m"
	},
	"display": { "format": "events_per_minute", "decimals": 2 }
}
```

## A number with thresholds (stat)

Lookups: `list_event_properties` for a `number` property.

```json panel
{
	"id": "error_rate",
	"title": "Errors in range",
	"type": "stat",
	"grid": { "x": 0, "y": 0, "w": 6, "h": 4 },
	"query": { "event_name": "error", "aggregation": "count", "interval": "auto" },
	"display": {
		"reduce": "sum",
		"thresholds": [{ "op": "gt", "value": 100, "color": "red" }, { "op": "gt", "value": 10, "color": "yellow" }, { "op": "gte", "value": 0, "color": "green" }]
	}
}
```

Thresholds are checked in order and the first match wins, so list the strictest first.

## Unique actors over the whole range (stat)

A series cannot count distinct actors across the whole range, so use the table form with one metric:

```json panel
{
	"id": "actors_total",
	"title": "Actors",
	"type": "stat",
	"grid": { "x": 0, "y": 0, "w": 6, "h": 4 },
	"query": {
		"filters": [{ "property": "event_name", "op": "neq", "value": "" }],
		"metrics": [{ "key": "actors", "aggregation": "unique_actors" }]
	},
	"display": { "format": "number" }
}
```

## Total across groups of a per-group snapshot

For an event sent every few minutes per group (for example `storage_sample` with a `bucket` property), summing the samples adds every sample in a bucket. Use `inner` to take the latest value of each group first, then `sum` those. Do not put `group_by` on the outer query: that gives one series per group.

```json panel
{
	"id": "storage_total",
	"title": "Storage across buckets",
	"type": "timeseries",
	"grid": { "x": 0, "y": 0, "w": 12, "h": 6 },
	"query": {
		"event_name": "storage_sample",
		"aggregation": "sum",
		"interval": "1h",
		"inner": { "group_by": ["bucket"], "aggregation": "latest" }
	},
	"display": { "format": "bytes" }
}
```

For the current total as a stat, use the same query with `display.reduce` `last`. `sum` and `avg` are rejected with `inner`, and the one-metric form cannot take `inner`.

```json panel
{
	"id": "storage_now",
	"title": "Storage now",
	"type": "stat",
	"grid": { "x": 12, "y": 0, "w": 6, "h": 4 },
	"query": {
		"event_name": "storage_sample",
		"aggregation": "sum",
		"interval": "1h",
		"inner": { "group_by": ["bucket"], "aggregation": "latest" }
	},
	"display": { "reduce": "last", "format": "bytes" }
}
```

## Events filtered by a variable

See filters-and-variables for a panel that uses `${region}` and the variable it needs.

## Metrics

For request rates, latency percentiles, gauges and per-minute counters from `source: "metrics"`, see the recipes in metrics. Look up the metric and its labels with `list_metrics` and `list_metric_labels` first.

## Retention of an actor cohort (stat)

Lookups: `list_actor_kinds` for the kind and its streams. A cohort metric needs `horizon_days` as a list of days, and no `interval`.

```json panel
{
	"id": "retention_7d",
	"title": "7-day retention",
	"type": "stat",
	"grid": { "x": 0, "y": 0, "w": 6, "h": 4 },
	"query": { "source": "actors", "actor_kind": "generic", "aggregation": "retention", "horizon_days": [7] },
	"display": { "format": "percent" }
}
```
