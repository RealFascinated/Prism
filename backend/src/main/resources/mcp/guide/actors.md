# Actor queries

An `actors` query counts the actors of one kind instead of events. Set `source: "actors"` and `actor_kind` to a kind the project enables; `generic` is always enabled. Panels, `preview_panel` and `validate_dashboard` treat an actor query like any other query.

## Fields

| Field | Use |
|---|---|
| `actor_kind` | Required. The kind of the actors. |
| `aggregation` or `metrics` | One metric, or several metrics that all belong to one family (below). |
| `interval` | `1d` or `auto` (UTC days). Daily, lifecycle and churn metrics need it. Session metrics take none and return one row. |
| `stream` | A stream the kind declares. Session and lifecycle metrics read only that stream. Without it, every stream of the kind counts. |
| `horizon_days` | Cohort metrics only: integers from 1 to {{actor_horizon_max}}. A cohort query needs at least one. |
| `acquisition_dimension` | Cohort metrics only: groups cohorts by a first-touch dimension the kind declares. |
| `acquisition_value` | Selects one group of `acquisition_dimension`: `{ "present": true, "value": "..." }`, or `{ "present": false }` for actors with no value. Needs `acquisition_dimension`. |
| `filters` | At most one filter: `eq` on the kind's partition key. |

## Metric families

A query names metrics of one family only.

- **Daily** (needs `interval`): {{actor_metrics_daily}}. Actors active on each UTC day, and their new and returning counts.
- **Cohort**: {{actor_metrics_cohort}}. Actors are grouped by the day they were first seen, and each horizon asks how many came back within that many days. `churn` needs `interval`.
- **Session** (no `interval`, one row): {{actor_metrics_session}}.
- **Lifecycle** (needs `interval`): {{actor_metrics_lifecycle}}. Connected and active time per day, with online-now and peak counts.

Not available yet: {{actor_metrics_unavailable}}.

## Coverage and building

Every answer carries `coverage`. Its `status` is:

- `building`: the kind's history is not complete yet. The query has no values, only coverage. Never read a missing value as zero.
- `partial`: the window starts before the retained history. The days before it are listed in `gaps`.
- `ready`: every day of the window is covered.

Days from `provisional_from` on may still change. Session results also report `estimated_sessions` (closed sessions whose end is estimated), `incomplete_sessions` and `censored_sessions` (sessions that began before the retained history and are left out of the counts).

## Limits and rejections

- A cohort query makes at most {{actor_max_cohort_probes}} probes: window days times horizons. Narrow the window or the horizons when it is over.
- Not allowed with the actors source: `event_name`, `metric`, `property`, `group_by`, `inner`, `cohort`, `per`, `value_buckets`, `order_by`, `limit`, `min_interval`. Split a query by partition with one panel per partition value.
- The window may span at most {{max_time_range_days}} days.
- A kind that the project does not enable is rejected with `unknown_actor_kind`.

## Example

```json panel
{
	"id": "daily_actors",
	"title": "Daily actors",
	"type": "timeseries",
	"grid": { "x": 0, "y": 0, "w": 12, "h": 6 },
	"query": { "source": "actors", "actor_kind": "generic", "aggregation": "dau", "interval": "1d" }
}
```
