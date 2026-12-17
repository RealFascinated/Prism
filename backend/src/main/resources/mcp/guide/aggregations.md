# Aggregations

An aggregation turns the events of one time bucket (or one table row) into a number.

{{aggregations}}

## Rules

- `property` names the property to aggregate. Without it, the aggregations that use a value read the event's own `value`.
- Numeric aggregations (`sum`, `avg`, `min`, `max`, `latest`, `earliest` and the percentiles) need a number property or an event value. Check the type with `list_event_properties`.
- `unique` counts distinct values of a property and always needs `property`. To count distinct actors use `unique_actors`, which takes none. Actor counts of a kind (`dau`, `retention`, `sessions` and the rest) are not event aggregations: they belong to an `actors` query, listed in the actors topic.
- `count` counts events and takes no property.
- `rate` is events per time unit and takes no property but needs `per` (`1s`, `1m`, `1h` or `1d`; a metric has its own `per`). In a series each bucket is its count divided by the bucket width measured in `per` units, so a 5 minute bucket with 10 events is 2 per minute. Show it with a format for the same time unit (`events_per_minute` for `per: "1m"`): formats never convert between per second and per minute. In a `metrics` entry of a table, stat or pie it is the count over the exact requested range in `per` units; in a `metrics` entry of a time series it is per bucket as above. Rates of several buckets average, they do not add up: a stat showing a rate series can use `avg`, `last`, `first`, `min` or `max` but not `sum`; use the `metrics` form for one rate over the whole range.
- `p50`, `p90`, `p95` and `p99` are exact percentiles of events: the same data always gives the same number. On a histogram metric they are read from buckets and accurate to about 1%.
- For metrics (`source: "metrics"`) only `sum`, `rate`, `avg`, `min`, `max`, `latest` and the percentiles apply, and which ones depends on the metric's kind: see metrics. `rate` counts per `per` unit as for events; `min_interval` keeps `auto` from choosing buckets narrower than the reports.
- `first_seen` and `last_seen` return the time of the oldest or newest event as epoch milliseconds. Show them with the `datetime` format.
- `share_of_cohort` is the percentage (0 to 100) of the cohort's actors who have the matching events, so show it with the `percent` format. Without a `cohort` the cohort is every identified actor with any event in the project in the time range, whatever the panel's event and filters. It is only available as a metric of a table, stat or pie query.
- `sum` of a `property` that no event has as a number is a gap, not 0.
- An empty bucket is 0 for the aggregations marked 0 in the table and has no value (a gap) for the rest, which charts show as a break in the line. Buckets before a series' first data point are always gaps, even for the aggregations marked 0, so a range that starts before the data does not pull a stat's `avg` or `min` down.

All names: {{aggregation_names}}.

## Choosing

| Question | Aggregation |
|---|---|
| How many times did it happen? | `count` |
| how many different actors or users? | `unique_actors` |
| Total of an amount | `sum` with `property` |
| Typical or average value | `avg`, or `p50` with `property` |
| Slow tail | `p95` or `p99` with `property`, or of a histogram metric |
| Requests per second from a counter metric | `rate` with `per: "1s"`, shown as `requests_per_second` |
| Current level (a gauge such as active sessions) | `latest` or `max` with `property` |
| Distinct countries, plans, versions | `unique` with `property` |
