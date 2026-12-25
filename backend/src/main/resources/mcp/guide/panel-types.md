# Panel types

The types are {{panel_types}}. Pick by the question, then give the query the shape that type needs.

| Type | Shows | Query shape |
|---|---|---|
| `timeseries` | Lines over time, one per group | `aggregation`, optional `group_by`, `interval` |
| `bar` | The same data as bars | Same as `timeseries` |
| `stat` | One big number | `aggregation` (reduced over the range, see `display.reduce`), or one entry in `metrics` with no `group_by` |
| `table` | Rows and columns | `metrics` (1 to {{max_metrics}} named columns) and usually `group_by` |
| `pie` | Share of a whole | Exactly one `group_by` and exactly one entry in `metrics`: each group is a slice, sized by the metric over the whole range |
| `heatmap` | How a histogram metric's values spread over time | `source: "metrics"`, a histogram `metric`, `value_buckets`, optional `filters` and `interval`; no `aggregation`, `metrics` or `group_by` |
| `row` | A section header | No query. See layout. |

## Details

- **timeseries and bar**: with `group_by` there is one series per group (at most {{max_groups}}; the groups with the highest value of the metric win, the highest single bucket for averages, uniques and percentiles, and the panel says when groups were left out). Without it there is one series.
- **stat**: shows one value. For a series query, `display.reduce` ({{reduce_options}}; default `last`) turns the series into the number. Use `sum` to total a `count` or `sum` aggregation over the range (exactly the range, previous-period change included); `sum` and `avg` are rejected for any other aggregation, and for `inner`, because unique counts, averages and percentiles of buckets cannot be added up. `last` shows the newest bucket (for a plain `count`, `sum` or unique count it skips a bucket that is still filling, because it is incomplete), and `first`, `min` and `max` pick one bucket. A stat can also use `metrics` with exactly one metric and no `group_by`, which is how to show unique actors, an average or a percentile over the whole range. Use it when you would otherwise reduce those with `sum` or `avg`. 
- **table**: needs `metrics` for numbers. Columns are the `group_by` fields followed by the metrics. `order_by` and `limit` apply only to tables and pies. Name columns nicely with `display.columns`.
- **pie**: a table query with exactly one `group_by` and exactly one metric, so any aggregation works, including `unique_actors` (an actor is counted once however many times they appear). The largest groups come first; `order_by` and `limit` cut the slices like a table. `display.max_slices` (2 to 20, default 8) folds the rest into `Other`. Pie-only display options are `donut`, `show_values` and `max_slices`.

An `actors` query (see actors) fits `timeseries` when it has an `interval` (daily, lifecycle and churn metrics), and `stat` or `table` when it has none (cohort retention, session and observed metrics). A time-series or bar actors panel needs `interval`. It cannot be a pie, because actors queries take no `group_by`.
- **heatmap**: time runs across and the value range of one histogram metric runs up, split into `value_buckets` columns (2 to {{max_value_buckets}}) that are even on a logarithmic scale. A cell is darker the more observations fell in it, so it shows the shape of a latency or size distribution that a p95 line hides. The value range is the lowest to the highest value seen in the time range, with `display.format` and `display.decimals` formatting the value axis. Observations that were not above zero are not shown. Use it on a histogram only (other kinds are rejected with `aggregation_not_supported_for_kind`). The only heatmap display option is `color_scale`.
- **timeseries** can also use `metrics` together with `interval`: one chart with several aggregations of one event (for example p50, p95, p99 and max of a latency property). Each series is named by its metric key; with `group_by` it is the group and then the key. Not available with the usage source.
- `metrics` is for `timeseries`, `table`, `stat` and `pie` panels; only a `timeseries` may combine it with `interval`.
- `display.y_axis` is only for `timeseries` and `bar`.

See display-and-formats for display options and recipes for complete panels.
