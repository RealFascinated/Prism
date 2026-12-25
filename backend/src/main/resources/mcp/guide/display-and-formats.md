# Display and formats

`display` controls how a data panel shows its result. It never changes the query. Leave out what you do not need.

## Number formats

`display.format` sets how numbers are shown (stat value, chart axis, tooltip, table metric columns). `display.decimals` (0 to 10) sets the digits after the point; left out, the number is rounded to a readable amount (`18.43`, `0.0167`) instead of showing every digit.

Formats: {{formats}}. Default `number`; `none` shows the plain number with no unit.

Rate formats only label the value, they never convert it. A query with `per: "1m"` returns a count per minute, so show it with a per-minute format (`events_per_minute`, `per_minute`); a per-second format on it would be wrong by 60. Pick the format that matches the query's `per` (or the bucket width for a plain count). A counter `rate` is units per time, so `bytes_per_second` fits a `rate` of a bytes counter with `per: "1s"`, and `milliseconds_per_second` fits a `rate` of a milliseconds counter (1,000 ms/s is one core fully busy).

Pick the id for the unit the value is already in; the output scales to a readable unit (`megabytes` 1500 shows `1.5 GB`, `milliseconds` 90000 shows `1.5 min`). Ids by group:

- Misc: `none`, `number`, `short` (1.2K, 3.4M), `scientific`.
- Percent: `percent` takes 0 to 100, `percent_unit` takes 0 to 1.
- Time: `nanoseconds`, `microseconds`, `milliseconds`, `seconds`, `minutes`, `hours`, `days` show one scaled unit; `duration_ms` and `duration_s` show `1h 2m 3s` style text; `datetime` reads epoch milliseconds, which is what `first_seen` and `last_seen` return; `datetime_s` reads epoch seconds.
- Data (IEC, 1024): `bytes`, `kibibytes`, `mebibytes`, `gibibytes`, `tebibytes`, `pebibytes`, `bits`, `kibibits`, `mebibits`, `gibibits`, `tebibits`.
- Data (SI, 1000): `bytes_si`, `kilobytes`, `megabytes`, `gigabytes`, `terabytes`, `petabytes`, `bits_si`, `kilobits`, `megabits`, `gigabits`, `terabits`.
- Data rate (IEC): `bytes_per_second`, `kibibytes_per_second`, `mebibytes_per_second`, `gibibytes_per_second`, `bits_per_second_iec`, `kibibits_per_second`, `mebibits_per_second`, `gibibits_per_second`.
- Data rate (SI): `bytes_per_second_si`, `kilobytes_per_second`, `megabytes_per_second`, `gigabytes_per_second`, `bits_per_second`, `kilobits_per_second`, `megabits_per_second`, `gigabits_per_second`.
- Frequency: `hertz`, `kilohertz`, `megahertz`, `gigahertz`, `rpm`.
- Throughput: `requests_per_second`, `requests_per_minute`, `requests_per_hour`, `requests_per_day`, `operations_per_second`, `operations_per_minute`, `operations_per_hour`, `operations_per_day`, `events_per_second`, `events_per_minute`, `events_per_hour`, `events_per_day`, `rows_per_second`, `messages_per_second`, `packets_per_second`, `transactions_per_second`; the named ones add a short unit (`events_per_minute` shows `12 evt/min`), and `per_second`, `per_minute`, `per_hour`, `per_day` add only the time unit (`12/min`). None of them scale or convert the number.
- Time rate: `nanoseconds_per_second`, `microseconds_per_second`, `milliseconds_per_second`, `seconds_per_second`, for example CPU time spent per second.
- CPU: `cpu_cores` takes cores and `cpu_millicores` takes millicores; both show `mCPU` below one core and `CPU` from one core up (`cpu_cores` 0.25 shows `250 mCPU`, `cpu_millicores` 1500 shows `1.5 CPU`). `cpu_cores_from_ms_per_second` takes a rate of milliseconds per second, always divides it by 1000 and shows `N CPU` (2500 shows `2.5 CPU`, 250 shows `0.25 CPU`, never mCPU). `core_seconds` takes seconds of CPU time and shows `core·s`, `core·min`, `core·h` or `core·d` (90 shows `1.5 core·min`).
- Bytes per item or per time: `bytes_per_operation`, `bytes_per_event`, `bytes_per_request`, `bytes_per_minute`, `bytes_per_hour`, `bytes_per_day` take bytes, scale in IEC steps (1024) and end in `/op`, `/event`, `/req`, `/min`, `/h` or `/d` (1536 with `bytes_per_event` shows `1.5 KiB/event`). They label the value only and never convert.
- Other: `ratio` shows the number followed by `×` (`2.5×`, for example a compression ratio) without scaling it; `short_si` abbreviates by 1000 as `k`, `M`, `G`, `T`, `P` with no space (1500 shows `1.5k`; `short` uses `K`, `M`, `B`, `T`); `datetime_s` reads epoch seconds where `datetime` takes milliseconds; `percentage_points` shows the number as given followed by ` pp` (`3.5 pp`), so pass a difference already in percent points, not a 0 to 1 fraction.
- Temperature: `celsius`, `fahrenheit`, `kelvin`.
- Currency: `currency_usd`, `currency_eur`, `currency_gbp`, `currency_jpy`, `currency_cad`, `currency_aud`, `currency_chf`, `currency_cny`, `currency_inr`.

## Thresholds

`display.thresholds` colours a value by rules checked in order; the first match wins. At most {{max_thresholds}} rules. Each is `{op, value, color}`.

- `op`: {{threshold_ops}}
- `color`: {{colors}}

A stat panel colours its value; a table colours cells of the column.

## Stat

`display.reduce` is how a series becomes the one number: {{reduce_options}}. Default `last`, the newest bucket (a plain `count`, `sum` or unique count skips a bucket that is still filling, because it is incomplete). `sum` and `avg` need a `count` or `sum` aggregation (`avg` is the average per bucket, so it depends on the interval); for unique counts, averages and percentiles over the range use `metrics` instead. Only stat panels have it.

## Axes

`display.y_axis` is `{min?, max?}` for `timeseries` and `bar` only. `min` must be below `max`. A missing end fits the data.

## Legend

`display.legend` ({{legend_options}}) places the legend of `timeseries`, `bar` and `pie` panels, or removes it with `hidden`. The default is `top` for `timeseries` and `bar` and `bottom` for `pie`. Use `hidden` or `right` on a chart with many series.

## Smooth lines

`display.smooth` (boolean, default `false`) draws the lines of a `timeseries` panel as smooth curves instead of straight segments. Only `timeseries` panels have it. Leave it off for counts or values where a curve could suggest points between buckets.

## Tables

`display.columns` is an object keyed by a metric key or a `group_by` field of the query (a key the query does not produce is rejected). Each column can have `label`, `format`, `decimals` and `thresholds`.

## Pie

`donut` (true or false), `show_values` ({{show_values_options}}) and `max_slices` (2 to 20). Only pie panels have them.

## Heatmap

`color_scale` ({{color_scale_options}}, default `blue`) sets the colour of the busiest cell. The value axis and cell tooltips use `format` and `decimals`, so set `format` to the unit the histogram records, such as `milliseconds`. Only heatmap panels have `color_scale`.

## Text values

`value_format` is one of {{value_format_options}}; `humanize` turns `new_user` into `New user`. `value_labels` maps a raw value to the text shown, such as `{"us": "United States"}`, in group values and series names.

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

## Actor counts

An `actors` query (see actors) returns counts and shares. Daily counts (`dau`, `wau`, `mau`, `new_actors`, `returning_actors`, `sessions`, `starters`, `ccu`, `pcu`) use `number`. Shares are 0 to 100: `retention`, `churn` and `stickiness` use `percent`. `first_seen` and `last_seen` use `datetime`.
