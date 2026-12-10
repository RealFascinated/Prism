# Display and formats

`display` controls how a data panel shows its result. It never changes the query. Leave out what you do not need.

## Number formats

`display.format` sets how numbers are shown (stat value, chart axis, tooltip, table metric columns). `display.decimals` (0 to 10) sets the digits after the point.

Formats: {{formats}}. Default `number`; `none` shows the raw value.

- `percent` takes 0 to 100 and `percent_unit` takes 0 to 1.
- `bytes` and `bits` use IEC units (KiB); the `_si` ones use SI units (kB).
- `duration_ms` and `duration_s` read the value as milliseconds or seconds.
- `datetime` reads epoch milliseconds, which is what `first_seen` and `last_seen` return.

## Thresholds

`display.thresholds` colours a value by rules checked in order; the first match wins. At most {{max_thresholds}} rules. Each is `{op, value, color}`.

- `op`: {{threshold_ops}}
- `color`: {{colors}}

A stat panel colours its value; a table colours cells of the column.

## Stat

`display.reduce` is how a series becomes the one number: {{reduce_options}}. Default `last`, the latest finished bucket. `sum` and `avg` need a `count` or `sum` aggregation (`avg` is the average per bucket, so it depends on the interval); for unique counts, averages and percentiles over the range use `metrics` instead. Only stat panels have it.

## Axes

`display.y_axis` is `{min?, max?}` for `timeseries` and `bar` only. `min` must be below `max`. A missing end fits the data.

## Tables

`display.columns` is an object keyed by a metric key or a `group_by` field of the query (a key the query does not produce is rejected). Each column can have `label`, `format`, `decimals` and `thresholds`.

## Pie

`donut` (true or false), `legend` ({{legend_options}}), `show_values` ({{show_values_options}}) and `max_slices` (2 to 20). Only pie panels have them.

## Text values

`value_format` is one of {{value_format_options}}; `humanize` turns `new_player` into `New player`. `value_labels` maps a raw value to the text shown, such as `{"us": "United States"}`, in group values and series names.

`series_name` names the single series of a time-series or bar panel without `group_by` (default `All events`), e.g. `{"series_name": "Purchases"}`; it is rejected with `group_by`, where `value_labels` renames the groups instead. A table column or metric is renamed with `columns.<key>.label`.

```json panel
{
	"id": "revenue",
	"title": "Revenue",
	"type": "stat",
	"grid": { "x": 0, "y": 0, "w": 6, "h": 4 },
	"query": { "event_name": "purchase", "aggregation": "sum", "property": "amount", "interval": "auto" },
	"display": {
		"reduce": "sum",
		"format": "currency_usd",
		"decimals": 2,
		"thresholds": [{ "op": "lt", "value": 100, "color": "red" }, { "op": "gte", "value": 100, "color": "green" }]
	}
}
```
