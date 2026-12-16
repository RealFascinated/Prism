# Examples

A complete dashboard for a game server. Names are examples: use the events and properties the project really has.

```json dashboard
{
	"schema_version": {{schema_version}},
	"time": { "from": "now-24h", "to": "now" },
	"refresh": "1m",
	"variables": [{ "name": "server", "label": "Server", "property": "server" }],
	"panels": [
		{ "id": "overview", "title": "Overview", "type": "row", "grid": { "x": 0, "y": 0, "w": 24, "h": 1 } },
		{
			"id": "players_now",
			"title": "Players online",
			"type": "stat",
			"grid": { "x": 0, "y": 1, "w": 6, "h": 4 },
			"query": {
				"event_name": "server_status",
				"aggregation": "latest",
				"property": "players_online",
				"filters": [{ "property": "server", "op": "eq", "value": "${server}" }],
				"interval": "auto"
			},
			"display": { "format": "number" }
		},
		{
			"id": "joins",
			"title": "Joins",
			"type": "stat",
			"grid": { "x": 6, "y": 1, "w": 6, "h": 4 },
			"query": { "event_name": "player_join", "aggregation": "count", "interval": "auto" },
			"display": { "reduce": "sum", "format": "number" }
		},
		{
			"id": "unique_players",
			"title": "Unique players",
			"type": "stat",
			"grid": { "x": 12, "y": 1, "w": 6, "h": 4 },
			"query": {
				"event_name": "player_join",
				"metrics": [{ "key": "players", "aggregation": "unique_actors" }]
			},
			"display": { "format": "number" }
		},
		{
			"id": "tps",
			"title": "Ticks per second",
			"type": "stat",
			"grid": { "x": 18, "y": 1, "w": 6, "h": 4 },
			"query": { "event_name": "server_status", "metrics": [{ "key": "tps", "aggregation": "avg", "property": "tps" }] },
			"display": {
				"decimals": 1,
				"thresholds": [{ "op": "lt", "value": 15, "color": "red" }, { "op": "lt", "value": 19, "color": "yellow" }, { "op": "gte", "value": 19, "color": "green" }]
			}
		},
		{
			"id": "players_over_time",
			"title": "Players over time",
			"type": "timeseries",
			"grid": { "x": 0, "y": 5, "w": 16, "h": 8 },
			"query": { "event_name": "server_status", "aggregation": "max", "property": "players_online", "group_by": ["server"], "interval": "auto" },
			"display": { "y_axis": { "min": 0 } }
		},
		{
			"id": "joins_by_platform",
			"title": "Joins by platform",
			"type": "pie",
			"grid": { "x": 16, "y": 5, "w": 8, "h": 8 },
			"query": { "event_name": "player_join", "group_by": ["platform"], "metrics": [{ "key": "joins", "aggregation": "count" }] },
			"display": { "legend": "right", "show_values": "percent" }
		},
		{ "id": "details", "title": "Details", "type": "row", "collapsed": false, "grid": { "x": 0, "y": 13, "w": 24, "h": 1 } },
		{
			"id": "top_worlds",
			"title": "Busiest worlds",
			"type": "table",
			"grid": { "x": 0, "y": 14, "w": 24, "h": 8 },
			"query": {
				"event_name": "player_join",
				"group_by": ["world"],
				"metrics": [
					{ "key": "joins", "aggregation": "count" },
					{ "key": "players", "aggregation": "unique_actors" }
				],
				"order_by": { "by": "joins", "direction": "desc" },
				"limit": 10
			},
			"display": { "columns": { "world": { "label": "World" }, "joins": { "label": "Joins" }, "players": { "label": "Players" } } }
		}
	]
}
```

How it is built:

- A row names each section, and panels sit below it from `y + 1`.
- The top row of stats is four panels of width 6, filling all {{grid_columns}} columns.
- Charts take 16 and 8 columns so the row is full.
- `${server}` in the first stat needs the `server` variable.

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
