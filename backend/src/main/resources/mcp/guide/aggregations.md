# Aggregations

An aggregation turns the events of one time bucket (or one table row) into a number.

{{aggregations}}

## Rules

- `property` names the property to aggregate. Without it, the aggregations that use a value read the event's own `value`.
- Numeric aggregations (`sum`, `avg`, `min`, `max`, `latest`, `earliest` and the percentiles) need a number property or an event value. Check the type with `list_event_properties`.
- `unique` counts distinct values of a property and always needs `property`. To count distinct actors use `unique_actors`, which takes none.
- `count` counts events and takes no property.
- `p50`, `p95` and `p99` are exact percentiles: the same data always gives the same number.
- `first_seen` and `last_seen` return the time of the oldest or newest event as epoch milliseconds. Show them with the `datetime` format.
- `share_of_cohort` is the percentage (0 to 100) of the cohort's actors who have the matching events, so show it with the `percent` format. Without a `cohort` the cohort is every identified actor with any event in the project in the time range, whatever the panel's event and filters. It is only available as a metric of a table, stat or pie query.
- `sum` of a `property` that no event has as a number is a gap, not 0.
- An empty bucket is 0 for the aggregations marked 0 in the table and has no value (a gap) for the rest, which charts show as a break in the line.

All names: {{aggregation_names}}.

## Choosing

| Question | Aggregation |
|---|---|
| How many times did it happen? | `count` |
| How many different players or users? | `unique_actors` |
| Total of an amount | `sum` with `property` |
| Typical or average value | `avg`, or `p50` with `property` |
| Slow tail | `p95` or `p99` with `property` |
| Current level (a gauge such as players online) | `latest` or `max` with `property` |
| Distinct countries, plans, versions | `unique` with `property` |
