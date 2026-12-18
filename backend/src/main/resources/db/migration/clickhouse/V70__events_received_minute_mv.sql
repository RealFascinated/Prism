-- Feeds events_received_minute from new inserts into events.
CREATE MATERIALIZED VIEW IF NOT EXISTS events_received_minute_mv TO events_received_minute AS
SELECT
	project_id,
	toStartOfMinute(received_at) AS received_minute,
	count()                      AS event_count,
	max(received_at)             AS max_received_at,
	max(timestamp)               AS max_timestamp,
	max(retention_days)          AS retention_days
FROM events
GROUP BY project_id, received_minute
