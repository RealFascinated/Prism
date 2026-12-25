# Actor queries

An `actors` query counts the actors of one kind instead of events. Set `source: "actors"` and `actor_kind` to a kind the project enables; `actor` is always enabled. Panels, `preview_panel` and `validate_dashboard` treat an actor query like any other query.

## Choosing the kind before writing the query

1. Call `list_actor_kinds` with the project id. It lists only the kinds the project enables, each with its `label`, its `streams` (the `id` you may put in `stream`), its partition key, its acquisition dimensions and its `pending` and `receiptUntil` state.
2. Use only those names. A kind or stream the list does not show is rejected.
3. Pick the kind the goal is about. Leave out `stream` to count every stream of the kind.
4. To split a panel by partition, add one `eq` filter on the kind's partition key with one value per panel. A query has at most one filter.

## Fields

| Field | Use |
|---|---|
| `actor_kind` | Required. The kind of the actors. |
| `aggregation` or `metrics` | One metric, or several metrics that all belong to one family (below). |
| `interval` | `1d` or `auto` (UTC days). Daily, lifecycle and churn metrics need it. Session metrics take none and return one row. |
| `stream` | A stream the kind declares. Session and lifecycle metrics read only that stream. Without it, every stream of the kind counts. |
| `horizon_days` | Cohort metrics only: a list of whole numbers from 1 to {{actor_horizon_max}}, for example `[7]`. A cohort metric needs at least one. |
| `acquisition_dimension` | Cohort metrics only: groups cohorts by a first-touch dimension the kind declares. |
| `acquisition_value` | Selects one group of `acquisition_dimension`: `{ "present": true, "value": "..." }`, or `{ "present": false }` for actors with no value. Needs `acquisition_dimension`. |
| `filters` | At most one filter: `eq` on the kind's partition key. It matches the partition's own events only, not proxied joins; use `server_scope` for a Minecraft server. |
| `server_scope` | A Minecraft server ID of the project. Counts that server's players, proxied joins included, as the events source does. Not with `filters`. |

## Metric families

A query names metrics of one family only.

- **Daily** (needs `interval`): {{actor_metrics_daily}}. Actors active on each UTC day, and their new and returning counts.
- **Cohort**: {{actor_metrics_cohort}}. Actors are grouped by the day they were first seen, and `horizon_days` asks how many came back within that many days. `churn` needs `interval`. A whole-range `cohort_size` counts every cohort the history covers, even one still maturing; `retained_actors` and `retention` use only cohorts whose horizon has passed, and `immature_cohorts` counts the cohorts left out of them.
- **Session** (no `interval`, one row): {{actor_metrics_session}}.
- **Lifecycle** (needs `interval`): {{actor_metrics_lifecycle}}. Connected and active time per day, with online-now and peak counts.
- **Retention matrix** (query endpoint only, not on dashboards): `aggregation` `retention_curve` with a `cohort_matrix` object (`period` day, week or month; `variant` exact, rolling or survival; `horizon_days`; `minimum_cohort`; optional `split` and `filters`), or `average_return_interval`, which returns the mean gap in milliseconds between an actor's active days.

- **Observed** (no `interval`, one row): {{actor_metrics_observed}}. Over the actors active in the window: `first_seen` is the earliest time any of them was seen (within retained history, possibly before `from`), `last_seen` the latest up to the end of the window. Epoch milliseconds (format `datetime`), null when nobody was active. Stat or table only.

## Session distributions

Query endpoint only, not on dashboards. Set `source: "actors"`, `actor_kind`, the window, and a `distribution` object `{ "measure": "..." }` with no `aggregation`, `metrics` or `interval`. The answer is in `distribution`, and every answer carries `coverage` as usual.

- `first_session_ms_buckets`: each actor's first session in the window, bucketed by its connected length in milliseconds. `edges` gives the bucket lower bounds and `counts` the actors per bucket.
- `early_dropoff`: first sessions shorter than ten minutes. `dropped` is that count, `eligible` the first sessions counted, `early_dropoff_rate` the ratio of the two.
- `second_session_gap_ms`: from the end of each first session to the next session, bucketed the same way, over a seven-day follow-up. `no_second` counts mature first sessions with no second session in that week.
- `playtime_ms_buckets`: each actor's connected time in the window, summed over its sessions and bucketed.
- `activity_grid`: one cell per ISO weekday (`weekday`, Monday 1 to Sunday 7) and UTC `hour`. `average_actors` is the mean distinct actors active in that hour over `observed_hours`; a cell with no observed hour has a null average.
- `event_count_per_actor_buckets`: each actor's count of one event in the window, bucketed as `edges` `[1, 2, 3, 6, 11, 31]`. Set `event_name` in the `distribution` object (required for this measure and the streak measure, rejected by the others).
- `event_streak_days_buckets`: each actor's longest run of consecutive UTC days with the event in the window, bucketed as `edges` `[1, 2, 4, 8, 15, 31]`. Set `event_name` in the `distribution` object.

Counts are actors. `pending` are starts whose outcome is not known yet, `censored` are first sessions that began before the retained history and are left out, and `estimated` are first sessions whose end is estimated. Each may move until its follow-up has settled. A count the data cannot give yet is `null` with `status` `building` or `partial`, never zero. Report a null as unknown.

The window may span at most {{actor_max_distribution_days}} days.


## Numeric samples

Query endpoint only, not on dashboards, and not an MCP tool option. Set `source: "actors"`, `actor_kind`, the window, and a `sample` object `{ "event_name": "...", "property": "...", "acquisition_dimension": "..." }` with no `aggregation`, `metrics`, `interval`, `group_by`, `filters` or other actor field. The answer is in `sample`.

- `event_name` and `property` name an event of the project type and one of its numeric properties.
- `acquisition_dimension` is a first-touch dimension the kind declares. Each group is one value of it.
- Each group has `value` (null for the Unknown group, where the actor has no value), `actors` (distinct actors), `samples` (values counted) and the median `p50` and 95th percentile `p95` of the values.
- At most {{max_groups}} groups with a value are returned, the ones with the most samples. `truncated` is true when more existed. The Unknown group is always returned, last.

The window may span at most {{actor_max_distribution_days}} days. A sample the data cannot give yet has `status` `building` or `partial` and no groups.

## Acquisition groups

Each actor records a first-touch value for every acquisition dimension of its kind, when it is first seen. Use `acquisition_dimension` with a cohort metric to split cohorts by that value.

- An actor with no value for the dimension is its own group. Select it with `{ "present": false }`, and label it "Unattributed" in titles and tables. Never drop that row and never read it as zero.
- Show each group with `acquisition_value` only when the panel is about that group; otherwise leave it out and the panel covers every group.

## Segment comparison

Query endpoint only, not on dashboards. Set `source: "actors"`, `actor_kind`, and a `segment_comparison` object `{ "baseline_day": "YYYY-MM-DD", "baseline": {...}, "split": {...} }` with no other actor field. Each event object is `{ "event_name": "...", "property": "...", "value": "..." }`; `property` and `value` are optional and go together. The baseline event is what the actors did on `baseline_day` (UTC). The split event sorts them into `matched` (sent the split event that day) and `unmatched`.

- Each group has `size` (actors in the baseline), `returned` (actors active on the outcome day, seven days after `baseline_day`), `return_rate` (`returned` over `size`), and `mean_connected_ms` (mean connected time over the seven days from the day after `baseline_day` through the outcome day).
- A group under 20 actors is `suppressed`: its counts and rates are null.
- An outcome day still in progress gives `status` `immature` with no groups. A sample the data cannot give yet has `status` `building` or `partial`.

## Segments

Query endpoint only, not on dashboards. A saved segment is a named predicate over the project's actors. Set `segment` to its ID on a daily, cohort or observed actor query, and the query counts only the actors that match it. A segment is for actors only and is not a dashboard filter.

A predicate is a tree. A leaf counts events of one `event_name` in a date range (`from` and `to`, inclusive UTC days). A `not`, `all` or `any` node combines other nodes. The leaves are:

- `event_count`: the actor has between `min` and `max` events in the range (`max` is optional).
- `first_occurrence`: the actor's first event of that name ever falls in the range.
- `property_equals`: the actor has an event of that name in the range whose `property` equals `value`.

```json
{
	"type": "all",
	"nodes": [
		{ "type": "event_count", "event_name": "player.death", "min": 1, "from": "2026-12-05", "to": "2026-12-05" },
		{ "type": "not", "node": { "type": "first_occurrence", "event_name": "player.join", "from": "2026-12-05", "to": "2026-12-05" } }
	]
}
```

A `not` counts the actors of the query that the inner node does not match, so actors with no events at all are included. Event names must be names the project has recorded.


Every answer carries `coverage`. Its `status` is:

- `building`: the kind's history is not complete yet. The query has no values, only coverage. Never read a missing value as zero, and say the history is still building.
- `partial`: the window starts before the retained history. The days before it are listed in `gaps`. Only the days after the gaps are complete.
- `ready`: every day of the window is covered.

Days from `provisional_from` on may still change, so a number for the newest days can move. Session results also report `estimated_sessions` (closed sessions whose end is estimated), `incomplete_sessions` and `censored_sessions` (sessions that began before the retained history and are left out of the counts). Tell the reader which of these applies before quoting a figure.

## Kinds the project does not enable

A project's type decides which kinds it enables. A kind not in `list_actor_kinds` is not enabled for the project, and a query on it fails with `unknown_actor_kind`. Do not invent a kind or build on one that the list does not show. Tell the user the project type does not enable that kind.

## Limits and rejections

- A cohort query makes at most {{actor_max_cohort_probes}} probes: window days times horizons. Narrow the window when it is over.
- Not allowed with the actors source: `event_name`, `metric`, `property`, `group_by`, `inner`, `cohort`, `per`, `value_buckets`, `order_by`, `limit`, `min_interval`. Split a query by partition with one panel per partition value.
- Presence answers (`presence` block: reach, first observations, concurrent-count series, acquisition breakdown) come from the query endpoint only. A dashboard panel or this server's tools reject a `presence` field.
- The window may span at most {{max_time_range_days}} days.
- A kind that the project does not enable is rejected with `unknown_actor_kind`.
- `horizon_days` outside 1 to {{actor_horizon_max}} is rejected with the path of the field.
- `segment` is rejected on dashboards and on session, lifecycle, presence, distribution, sample and retention queries.
- `segment_comparison` is rejected on dashboards and on every other actor query shape; `event_name` on a distribution is rejected unless its measure is an event measure.

## Examples

Daily actors:

```json panel
{
	"id": "daily_actors",
	"title": "Daily actors",
	"type": "timeseries",
	"grid": { "x": 0, "y": 0, "w": 12, "h": 6 },
	"query": { "source": "actors", "actor_kind": "actor", "aggregation": "dau", "interval": "1d" }
}
```

Retention of a cohort at 7 days, over the whole range:

```json panel
{
	"id": "retention_7d",
	"title": "7-day retention",
	"type": "stat",
	"grid": { "x": 0, "y": 0, "w": 6, "h": 4 },
	"query": { "source": "actors", "actor_kind": "actor", "aggregation": "retention", "horizon_days": [7] },
	"display": { "format": "percent" }
}
```
