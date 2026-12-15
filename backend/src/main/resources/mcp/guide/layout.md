# Layout

The grid has {{grid_columns}} columns and unlimited rows. Each panel has `grid` with whole numbers:

| Field | Range | Meaning |
|---|---|---|
| `x` | 0 to 23 | Left column. |
| `y` | 0 to 10000 | Top row. |
| `w` | 1 to {{grid_columns}} | Width in columns. |
| `h` | 1 to 100 | Height in rows. |

`x + w` can be at most {{grid_columns}}. Panels in the same area must not overlap, and leaving gaps looks broken: fill each row of panels so the widths add up to {{grid_columns}}.

## Sizes that work

| Type | Usual size (w x h) | Smallest |
|---|---|---|
| `stat` | 6 x 4 (four across) | 3 x 3 |
| `timeseries`, `bar`, `table` | 12 x 8 (two across) | 6 x 4 |
| `pie` | 8 x 8 | 4 x 4 |
| `heatmap` | 12 x 8 | 6 x 4 |

A full-width chart is 24 x 8.

## Rows

A `row` panel is a section header. It must have `w` of {{grid_columns}} and `h` of 1, and no `query`, `display` or `description`. The panels below it, up to the next row, belong to it. `collapsed: true` starts the section hidden; `false` (the default, written in when you leave it out) shows it. Only rows have `collapsed`.

Place a row at `y`, then its panels from `y + 1`. The next row goes below the tallest panel of the section.

```json dashboard
{
	"schema_version": {{schema_version}},
	"time": { "from": "now-24h", "to": "now" },
	"panels": [
		{ "id": "traffic", "title": "Traffic", "type": "row", "grid": { "x": 0, "y": 0, "w": 24, "h": 1 } },
		{
			"id": "events_now",
			"title": "Events",
			"type": "stat",
			"grid": { "x": 0, "y": 1, "w": 6, "h": 4 },
			"query": { "aggregation": "count", "filters": [{ "property": "event_name", "op": "neq", "value": "" }] }
		},
		{
			"id": "events_over_time",
			"title": "Events over time",
			"type": "timeseries",
			"grid": { "x": 6, "y": 1, "w": 18, "h": 8 },
			"query": { "aggregation": "count", "filters": [{ "property": "event_name", "op": "neq", "value": "" }], "interval": "auto" }
		},
		{ "id": "details", "title": "Details", "type": "row", "collapsed": true, "grid": { "x": 0, "y": 9, "w": 24, "h": 1 } }
	]
}
```
