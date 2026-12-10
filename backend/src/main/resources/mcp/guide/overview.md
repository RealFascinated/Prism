# Overview

A dashboard is one JSON document (the definition) with a name. It is saved per project and shown in the Prism web app.

## Top-level fields

| Field | Required | Meaning |
|---|---|---|
| `schema_version` | yes | Must be exactly {{schema_version}}. Any other number is rejected. |
| `time` | yes | Default time range `{"from": ..., "to": ...}`. See filters-and-variables for the syntax. |
| `panels` | yes | The panels and rows. |
| `refresh` | no | Auto-refresh interval: {{refresh_options}}. Default `off`. |
| `variables` | no | Dropdowns that fill filter values, at most {{max_variables}}. |
| `shared_crosshair` | no | `true` shows the hover pointer at the same time in all time-series panels. |

No other fields are allowed. The full shape is in get_dashboard_schema.

You can leave out anything with a default. The server saves the dashboard with every default written out (`refresh`, `shared_crosshair`, a row's `collapsed`, `display.format`, `query.source` and so on), so `get_dashboard` shows them even though you did not send them.

## Panels

Every panel has `id`, `title`, `type` and `grid`. The types are {{panel_types}}.

- `id` is a name made of letters, digits and underscores, starting with a letter or underscore, unique in the dashboard. Keep ids stable when editing: they are how panels are referred to.
- `title` is 1 to 100 characters.
- Data panels also have `query` (what to compute) and optionally `display` (how to show it) and `description` (help text, up to 300 characters).
- `row` is a section header: it has no query, no display and no description.

## Where to read next

- workflow: the order to work in.
- layout: where panels go.
- queries and aggregations: what a panel computes.
- metrics and instrumenting: counters, gauges and histograms (`source: "metrics"`), and how a service reports them.
- recipes: complete panels for common goals.
- pitfalls: the mistakes that waste the most time.

A minimal valid dashboard:

```json dashboard
{
	"schema_version": {{schema_version}},
	"time": { "from": "now-24h", "to": "now" },
	"panels": [
		{
			"id": "events_total",
			"title": "Events",
			"type": "stat",
			"grid": { "x": 0, "y": 0, "w": 6, "h": 4 },
			"query": {
				"aggregation": "count",
				"filters": [{ "property": "event_name", "op": "neq", "value": "" }],
				"interval": "auto"
			}
		}
	]
}
```
