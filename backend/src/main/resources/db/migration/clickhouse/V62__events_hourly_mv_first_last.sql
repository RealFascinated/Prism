-- Replaces the view in one atomic step, so no insert is missed by it: both versions write the same rollup rows, the new one with the first and last event time.
CREATE OR REPLACE MATERIALIZED VIEW events_hourly_mv TO events_hourly AS
SELECT
	project_id,
	event_name,
	toStartOfHour(timestamp)   AS hour,
	count()                    AS event_count,
	countIf(value IS NOT NULL) AS value_count,
	ifNull(sum(value), 0)      AS value_sum,
	min(value)                 AS value_min,
	max(value)                 AS value_max,
	max(retention_days)        AS retention_days,
	min(timestamp)             AS first_at,
	max(timestamp)             AS last_at
FROM events
GROUP BY project_id, event_name, hour
