-- Fills events_received_minute with the events that existed before V70. It does nothing when the rollup already has rows, so a repeat cannot count twice.
INSERT INTO events_received_minute
SELECT
	project_id,
	toStartOfMinute(received_at) AS received_minute,
	count()                      AS event_count,
	max(received_at)             AS max_received_at,
	max(timestamp)               AS max_timestamp,
	max(retention_days)          AS retention_days
FROM events
WHERE (SELECT count() FROM events_received_minute) = 0
GROUP BY project_id, received_minute
