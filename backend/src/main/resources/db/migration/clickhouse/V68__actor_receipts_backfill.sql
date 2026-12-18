-- Fills actor_receipts with the retained receipts that existed before V67. Safe to run again: the aggregate extrema merge
-- to the same values.
INSERT INTO actor_receipts
SELECT
	project_id,
	actor_kind,
	toStartOfMinute(received_at) AS received_minute,
	actor_id,
	event_name,
	min(received_at)           AS min_received_at,
	max(received_at)           AS max_received_at,
	min(timestamp)             AS min_timestamp,
	max(timestamp)             AS max_timestamp,
	max(retention_days)        AS retention_days
FROM events
WHERE actor_id != ''
GROUP BY project_id, actor_kind, received_minute, actor_id, event_name
