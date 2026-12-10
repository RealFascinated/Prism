# Panel types

The types are {{panel_types}}. Pick by the question, then give the query the shape that type needs.

| Type | Shows | Query shape |
|---|---|---|
| `timeseries` | Lines over time, one per group | `aggregation`, optional `group_by`, `interval` |
| `bar` | The same data as bars | Same as `timeseries` |
| `stat` | One big number | `aggregation` (reduced over the range, see `display.reduce`), or one entry in `metrics` with no `group_by` |
| `table` | Rows and columns | `metrics` (1 to {{max_metrics}} named columns) and usually `group_by` |
| `pie` | Share of a whole | `aggregation` and exactly one `group_by`: each group is a slice |
| `row` | A section header | No query. See layout. |

## Details

- **timeseries and bar**: with `group_by` there is one series per group (at most {{max_groups}}, the most frequent win). Without it there is one series.
- **stat**: shows one value. For a series query, `display.reduce` ({{reduce_options}}; default `last`) turns the series into the number. Use `sum` to total a count over the range. A stat can also use `metrics` with exactly one metric and no `group_by`, which is how to show a value no series can give, such as unique actors over the whole range.
- **table**: needs `metrics` for numbers. Columns are the `group_by` fields followed by the metrics. `order_by` and `limit` apply only to tables. Name columns nicely with `display.columns`.
- **pie**: exactly one `group_by`. `display.max_slices` (2 to 20, default 8) folds the rest into `Other`. Pie-only display options are `donut`, `legend`, `show_values` and `max_slices`.
- `metrics` is only for `table` and `stat` panels.
- `display.y_axis` is only for `timeseries` and `bar`.

See display-and-formats for display options and recipes for complete panels.
