# Filters, variables and time

## Filters

A filter is `{property, op, value}`. `property` is a property key, `actor_id` or `event_name`. A filter on `actor_id` needs the query's `actor_kind`. At most {{max_filters}} filters per query. An `actors` query takes at most one, an `eq` on the kind's partition key (see actors).

Operators: {{filter_operators}}.

| Operator | Value | Meaning |
|---|---|---|
| `eq`, `neq` | string, number or boolean | Equal, not equal. An event without the property reads as an empty text, so `neq` keeps it and `eq` with `""` finds it |
| `in` | list of 1 to {{max_in_values}} values | Equal to any of them |
| `contains`, `starts_with`, `ends_with` | text | Text match |
| `gt`, `lt` | number | Greater or less than. Not for `event_name`. |

All text operators (`eq`, `neq`, `in`, `contains`, `starts_with`, `ends_with`) are case-sensitive: `eu` does not match `EU`. List each spelling with `in` to match several.

**All events:** a query with no `event_name` needs a filter on `event_name`. To count every event use `{"property": "event_name", "op": "neq", "value": ""}`. To select by prefix use `starts_with`.

## Variables

A variable is a dropdown the viewer uses to fill a filter value:

```json
{ "name": "region", "label": "Region", "property": "region", "default": "eu" }
```

- `name` is an identifier, unique in the dashboard.
- `property` is the property key (or `actor_id`) whose values fill the dropdown. A variable on `actor_id` also takes `actor_kind`, the kind of those actors, and a query that filters on it must name the same `actor_kind`.
- `default` is used until the viewer picks one.
- A filter uses the variable with a `value` of exactly `${region}`. It cannot be part of a longer text. Naming a variable that does not exist is rejected.
- For `in`, the variable stands for the list; for `gt` and `lt` it must hold a number.
- A variable with no value (nothing picked and no `default`) drops its filter, so the panel covers every value. A `gt` or `lt` variable whose value is not a number drops its filter too.

```json panel
{
	"id": "orders_by_region",
	"title": "Orders in region",
	"type": "timeseries",
	"grid": { "x": 0, "y": 0, "w": 12, "h": 8 },
	"query": {
		"event_name": "order_placed",
		"aggregation": "count",
		"filters": [{ "property": "region", "op": "eq", "value": "${region}" }],
		"interval": "auto"
	}
}
```

This panel needs the variable `region` in the dashboard's `variables`. In `preview_panel` pass its value in `variables`; a variable you leave out or leave empty drops its filter, as in the viewer. Saving still requires the variable to exist in the dashboard's `variables`.

## Time

`time.from` and `time.to` are each one of:

- `now`
- `now-<number><unit>` with unit `m`, `h`, `d` or `w`, such as `now-24h` or `now-7d`
- an RFC 3339 time such as `2026-01-31T12:00:00Z`

`from` must be before `to`. Buckets are in UTC: an `interval` of `1d` is a UTC day, not the viewer's local day. Common defaults: `now-24h` to `now` for live dashboards, `now-30d` to `now` for trends.
