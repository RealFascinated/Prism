CREATE MATERIALIZED VIEW IF NOT EXISTS events_hourly_mv TO events_hourly AS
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
