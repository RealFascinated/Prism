# Pitfalls

Most rejected or empty panels come from one of these.

1. **No event.** A query needs `event_name` or a filter on `event_name`. To count everything use `{"property": "event_name", "op": "neq", "value": ""}`. Never both.
2. **Invented names.** An event name or property key that does not exist gives an empty panel, not an error. Take names from `list_event_names` and `list_event_properties`. `preview_panel` hints at the closest real name. For metrics use `list_metrics`, `list_metric_labels` and `list_label_values`.
3. **Wrong property type.** `sum`, `avg`, `min`, `max`, `latest`, `earliest` and the percentiles need a number. A property that is missing or not a number is skipped; when no event has a number the bucket is empty (a gap, not 0), including for `sum`.
4. **`unique` without `property`.** It always needs one. Count distinct actors with `unique_actors`.
5. **`metrics` on the wrong panel.** Only `timeseries`, `table`, `stat` and `pie` panels have `metrics`. A stat takes exactly one metric and no `group_by`; a pie takes exactly one metric and one `group_by`. With `metrics` do not send `aggregation`, `property` or `inner`; only a `timeseries` may send `interval` (a table, stat or pie may not).
6. **Pie without one `group_by` and one metric.** Exactly one of each, no more, no less. A pie with `aggregation` instead of `metrics` is rejected.
7. **`share_of_cohort`** works only as a metric of a table, stat or pie query.
8. **Grid.** {{grid_columns}} columns, and `x + w` can be at most {{grid_columns}}. Rows are `w` {{grid_columns}} and `h` 1. Do not overlap panels or leave gaps.
9. **Rows with extras.** A `row` has no `query`, `display` or `description`. Only rows have `collapsed`.
10. **Variables.** A filter value must be exactly `${name}`, and `name` must exist in `variables`. `${name}` inside longer text is not substituted.
11. **Time syntax.** `now`, `now-24h`, `now-7d` (units m, h, d, w) or an RFC 3339 time. Not `-24h`, `24h` or `yesterday`.
12. **Too many groups or buckets.** At most {{max_group_by}} `group_by` fields, {{max_groups}} series or rows, {{max_filters}} filters and {{max_buckets}} buckets. Use `interval: "auto"` unless you need a fixed width; add `min_interval` to stop `auto` picking buckets narrower than you want. A fixed `interval` narrower than `min_interval` is rejected.
13. **Display options on the wrong panel.** `reduce` is for stat, `y_axis` for timeseries and bar, `legend` for timeseries, bar and pie, `smooth` for timeseries, and `donut`, `show_values` and `max_slices` for pie. `display.columns` keys must be metric keys or `group_by` fields of the query.
14. **Summing a rate.** A stat over a `rate` series cannot use `reduce: "sum"`; use `avg`, `last`, `min` or `max`, or the `metrics` form for one rate over the whole range. A `rate` always needs `per`.
15. **Wrong version.** `schema_version` must be {{schema_version}}.
16. **Duplicate ids.** Panel ids and variable names must be unique.
17. **Stale edits.** Always send the dashboard version you just read as `expectedVersion`. If saving fails with a version conflict, read the dashboard again and redo the change.
18. **Empty is not wrong.** A new key or event can take a few minutes to appear in the discovery tools. If a panel is empty, check the time range first, then the hints from `preview_panel`.
19. **Metrics mixed with events.** A query with `source: "metrics"` needs `metric` and cannot have `event_name`; an event query cannot have `metric`. An aggregation the metric's kind cannot do (`p95` of a gauge, `latest` of a histogram) is rejected with `aggregation_not_supported_for_kind`. `rate` always needs `per`. A label with many values (ids, urls) overflows into `__overflow__`: see metrics.
20. **Heatmap on the wrong data.** A `heatmap` needs `source: "metrics"`, a histogram `metric` and `value_buckets`, and no `aggregation`, `metrics` or `group_by`; `value_buckets` is only for heatmaps. `color_scale` is only for heatmaps.
21. **Rate format that does not match `per`.** Formats never convert between per second, per minute and per hour. A `rate` with `per: "1m"` needs a per-minute format (`events_per_minute`, `per_minute`), not `events_per_second`; a counter rate is units per time, so pick the unit format that names both (`bytes_per_second`, `milliseconds_per_second`).
22. **Actor kind, stream or preset guessed.** Take kinds and streams from `list_actor_kinds`. A kind the project does not enable is rejected with `unknown_actor_kind`; a preset the pack offers but the project has not enabled is not in that list, so say so instead of building on it. Actors panels are in their own `actors` topic.
23. **Zero from a building history.** An actors query with `coverage.status` `building` has no values yet. Report that the history is building, not a zero. A `partial` window is accurate only after its `gaps`.
