-- Feeds actor_day from new inserts into events, keeping only the names that are active in actor_activity_names (or every event for a kind that counts all of them). Never populated from history: the backfill job fills that.
CREATE MATERIALIZED VIEW IF NOT EXISTS actor_day_mv TO actor_day AS
SELECT
	project_id,
	actor_kind,
	toDate(timestamp, 'UTC') AS day,
	event_name,
	actor_id,
	min(timestamp)           AS first_at,
	max(timestamp)           AS last_at,
	max(retention_days)      AS retention_days
FROM events
WHERE actor_id != ''
	AND ((project_id, actor_kind, event_name) IN (SELECT project_id, actor_kind, event_name FROM actor_activity_names GROUP BY project_id, actor_kind, event_name HAVING argMax(active, revision) = 1)
		OR (project_id, actor_kind, '') IN (SELECT project_id, actor_kind, event_name FROM actor_activity_names GROUP BY project_id, actor_kind, event_name HAVING argMax(active, revision) = 1))
GROUP BY project_id, actor_kind, day, event_name, actor_id;
