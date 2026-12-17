# Examples

A complete dashboard for one project. Names are examples: use the events and properties the project really has.

```json dashboard
{
	"schema_version": {{schema_version}},
	"time": { "from": "now-24h", "to": "now" },
	"refresh": "1m",
	"variables": [{ "name": "region", "label": "Region", "property": "region" }],
	"panels": [
		{ "id": "overview", "title": "Overview", "type": "row", "grid": { "x": 0, "y": 0, "w": 24, "h": 1 } },
		{
			"id": "active_now",
			"title": "Active sessions",
			"type": "stat",
			"grid": { "x": 0, "y": 1, "w": 6, "h": 4 },
			"query": {
				"event_name": "session_heartbeat",
				"aggregation": "latest",
				"property": "active_sessions",
				"filters": [{ "property": "region", "op": "eq", "value": "${region}" }],
				"interval": "auto"
			},
			"display": { "format": "number" }
		},
		{
			"id": "signups",
			"title": "Sign-ups",
			"type": "stat",
			"grid": { "x": 6, "y": 1, "w": 6, "h": 4 },
			"query": { "event_name": "user_signup", "aggregation": "count", "interval": "auto" },
			"display": { "reduce": "sum", "format": "number" }
		},
		{
			"id": "unique_actors",
			"title": "Unique actors",
			"type": "stat",
			"grid": { "x": 12, "y": 1, "w": 6, "h": 4 },
			"query": {
				"event_name": "user_signup",
				"metrics": [{ "key": "actors", "aggregation": "unique_actors" }]
			},
			"display": { "format": "number" }
		},
		{
			"id": "response_time",
			"title": "Average response time (ms)",
			"type": "stat",
			"grid": { "x": 18, "y": 1, "w": 6, "h": 4 },
			"query": { "event_name": "request", "metrics": [{ "key": "response_ms", "aggregation": "avg", "property": "response_ms" }] },
			"display": {
				"decimals": 0,
				"thresholds": [{ "op": "gte", "value": 500, "color": "red" }, { "op": "gte", "value": 200, "color": "yellow" }, { "op": "lt", "value": 200, "color": "green" }]
			}
		},
		{
			"id": "active_over_time",
			"title": "Active sessions over time",
			"type": "timeseries",
			"grid": { "x": 0, "y": 5, "w": 16, "h": 8 },
			"query": { "event_name": "session_heartbeat", "aggregation": "max", "property": "active_sessions", "group_by": ["region"], "interval": "auto" },
			"display": { "y_axis": { "min": 0 } }
		},
		{
			"id": "signups_by_platform",
			"title": "Sign-ups by platform",
			"type": "pie",
			"grid": { "x": 16, "y": 5, "w": 8, "h": 8 },
			"query": { "event_name": "user_signup", "group_by": ["platform"], "metrics": [{ "key": "signups", "aggregation": "count" }] },
			"display": { "legend": "right", "show_values": "percent" }
		},
		{ "id": "details", "title": "Details", "type": "row", "collapsed": false, "grid": { "x": 0, "y": 13, "w": 24, "h": 1 } },
		{
			"id": "top_regions",
			"title": "Busiest regions",
			"type": "table",
			"grid": { "x": 0, "y": 14, "w": 24, "h": 8 },
			"query": {
				"event_name": "user_signup",
				"group_by": ["region"],
				"metrics": [
					{ "key": "signups", "aggregation": "count" },
					{ "key": "actors", "aggregation": "unique_actors" }
				],
				"order_by": { "by": "signups", "direction": "desc" },
				"limit": 10
			},
			"display": { "columns": { "region": { "label": "Region" }, "signups": { "label": "Sign-ups" }, "actors": { "label": "Actors" } } }
		}
	]
}
```

How it is built:

- A row names each section, and panels sit below it from `y + 1`.
- The top row of stats is four panels of width 6, filling all {{grid_columns}} columns.
- Charts take 16 and 8 columns so the row is full.
- `${region}` in the first stat needs the `region` variable.

## A service dashboard from metrics

Request rate and p95 latency by route, and the newest memory level, from a counter, a histogram and a gauge. Look up the metric names with `list_metrics` first.

```json dashboard
{
	"schema_version": {{schema_version}},
	"time": { "from": "now-6h", "to": "now" },
	"panels": [
		{
			"id": "memory_now",
			"title": "Memory",
			"type": "stat",
			"grid": { "x": 0, "y": 0, "w": 6, "h": 4 },
			"query": { "source": "metrics", "metric": "memory_bytes", "aggregation": "latest", "interval": "auto", "min_interval": "1m" },
			"display": { "format": "bytes" }
		},
		{
			"id": "request_rate",
			"title": "Requests per second",
			"type": "timeseries",
			"grid": { "x": 0, "y": 4, "w": 12, "h": 8 },
			"query": { "source": "metrics", "metric": "http_requests", "aggregation": "rate", "per": "1s", "group_by": ["route"], "interval": "auto", "min_interval": "1m" },
			"display": { "format": "requests_per_second" }
		},
		{
			"id": "latency_p95",
			"title": "p95 latency by route",
			"type": "timeseries",
			"grid": { "x": 12, "y": 4, "w": 12, "h": 8 },
			"query": { "source": "metrics", "metric": "http_latency_ms", "aggregation": "p95", "group_by": ["route"], "interval": "auto", "min_interval": "1m" }
		}
	]
}
```

## Actors overview

A dashboard of one actor kind: daily active actors and their 7-day retention. Take the kind from `list_actor_kinds`.

```json dashboard
{
	"schema_version": {{schema_version}},
	"time": { "from": "now-30d", "to": "now" },
	"refresh": "1m",
	"panels": [
		{
			"id": "daily_actors",
			"title": "Daily actors",
			"type": "timeseries",
			"grid": { "x": 0, "y": 0, "w": 18, "h": 6 },
			"query": { "source": "actors", "actor_kind": "generic", "aggregation": "dau", "interval": "1d" }
		},
		{
			"id": "retention_7d",
			"title": "7-day retention",
			"type": "stat",
			"grid": { "x": 18, "y": 0, "w": 6, "h": 6 },
			"query": { "source": "actors", "actor_kind": "generic", "aggregation": "retention", "horizon_days": [7] },
			"display": { "format": "percent" }
		}
	]
}
```
