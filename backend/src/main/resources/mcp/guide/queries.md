# Queries

A panel's `query` is the query object without `from` and `to`: those come from the dashboard time range.

## Fields

| Field | Meaning |
|---|---|
| `event_name` | The one event to read. Use a name from `list_event_names`. Not allowed with source `metrics`. |
| `metric` | Source `metrics` only, and required there: a name from `list_metrics`. See metrics. |
| `aggregation` | How each time bucket is reduced. Required unless `metrics` is used. See aggregations. |
| `property` | A property to aggregate instead of the event value. Allowed only with some aggregations. |
| `group_by` | Up to {{max_group_by}} fields to split by: property keys, `actor_id` or `event_name`. |
| `actor_kind` | The kind of the actors that `actor_id` names, one the project enables (`generic` is always enabled). Required wherever `actor_id` is used in `group_by`, `property`, `filters`, `inner` or `cohort`; it also limits the events read to that kind. Not allowed with `usage` or `metrics`. |
| `actor_kind`, `stream`, `horizon_days`, `acquisition_dimension`, `acquisition_value` | Only with source `actors`, which has its own topic: see actors. Get the kinds and streams from `list_actor_kinds`. |
| `filters` | Up to {{max_filters}} conditions every event must meet. See filters-and-variables. |
| `interval` | Bucket width: {{intervals}}. Default `auto`, which picks a width from the time range. With `metrics`, only a time-series panel may set it. |
| `min_interval` | Narrowest bucket width, a fixed interval from the same list. `auto` is raised to at least this; a fixed `interval` narrower than it is rejected. Not allowed with `metrics` unless `interval` is set. |
| `per` | Required with `aggregation: "rate"`: `1s`, `1m`, `1h` or `1d`. |
| `metrics` | 1 to {{max_metrics}} named metrics, each `{key, aggregation, property?, per?}` (`per` only for `rate`). Replaces `aggregation` and `property`. Without `interval` it is the table form; with `interval` on a time-series panel it draws one series per metric. |
| `order_by` | Table and pie form: `{by, direction}` where `by` is a metric key or a `group_by` field and `direction` is one of {{sort_directions}}. Default: first metric, `desc`; a table saved without `order_by` gets that default written in. |
| `limit` | Table and pie form: most rows, at most {{max_groups}}. |
| `value_buckets` | Heatmap form of a histogram metric: how many value columns to split the value range into, 2 to {{max_value_buckets}}. Replaces `aggregation`; not allowed with `group_by`, `metrics`, `per`, `order_by` or `limit`. |
| `cohort` | Only count events of actors who also had a matching event in the range. |
| `inner` | Two-stage query: aggregate per inner group first, then combine. |
| `source` | {{query_sources}}. Default `events`. |

## Choosing the events

Every query needs exactly one of:

- `event_name`: one event, or
- a filter on `event_name`, for example to count every event (the all-events idiom) or all events starting with a prefix.

Using both is rejected, and so is using neither.

## Time series or table

Without `metrics` the result is a series per group over time buckets. With `metrics` and an `interval` on a time-series panel it is several series in one chart, such as p50, p95 and p99 of one property: one series per metric key, and per group with `group_by`, ranked by the first metric; `order_by`, `limit` and `inner` do not apply. A series is named by its metric key, or by the group and then the key with `group_by`. With `metrics` and no `interval` it is a table: one row per group over the whole range, no buckets, so `unique_actors` counts each actor once per row. Table, stat (one metric, no `group_by`) and pie (one metric, one `group_by`) panels use this form.

The time range can be at most {{max_time_range_days}} days and a query can produce at most {{max_buckets}} buckets; with `auto` the width is chosen for you. A fixed small `interval` over a long range is rejected. Set `min_interval` to keep `auto` from choosing buckets narrower than the data supports, for example `1m` for events that arrive a few times an hour.

## Cohort

`cohort` is `{event_name, filters?}`. It keeps only events of actors who have a matching event in the range. Combined with the `share_of_cohort` metric it answers conversion questions. Cohort filters cannot use `event_name`.

## Server scope

`server_scope` is the ID of a Minecraft server of the project, valid with `source: "events"` and `source: "actors"`. It keeps the events that server reported itself, plus the proxied joins a proxy routed to it by the backend name it is linked with. Use it to count one server's players; a `server` filter misses the proxied joins. A backend name shared by two servers counts for neither.

## Two-stage queries (`inner`)

`inner` is `{group_by, aggregation, property?}` and `aggregation` then combines the per-group results, for example the average of each actor's total. With `inner`, `aggregation` must be one of {{outer_aggregations}}. Put `property` inside `inner`.

## Metrics source

`source: "metrics"` reads counters, gauges and histograms. It takes `metric` instead of `event_name`, and `group_by` and `filters` name label keys (`list_metric_labels`). `aggregation` must fit the metric's kind: counters `sum` and `rate`, gauges `latest`, `avg`, `min`, `max`, histograms the percentiles `p50`, `p90`, `p95`, `p99` and also `avg`, `min`, `max`, `sum`, `rate`. `rate` needs `per`. `interval`, `min_interval` and the `metrics` table form work as for events; `cohort`, `inner`, `unique` and `unique_actors` do not. See metrics.

## Usage source

`source: "usage"` reads Prism's own daily ingest counters instead of events. It needs `aggregation: "sum"`, `property` set to one of {{usage_properties}} and a `1d` or `auto` interval, and cannot use `event_name`, `filters`, `group_by`, `inner`, `cohort`, `order_by` or `limit`. Days that start inside the range count, so `now-30d` covers 30 days. It is for dashboards about ingest volume, not about the project's own events.
