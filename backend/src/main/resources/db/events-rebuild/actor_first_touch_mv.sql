CREATE MATERIALIZED VIEW IF NOT EXISTS actor_first_touch_mv TO actor_first_touch AS
SELECT
	events.project_id  AS project_id,
	events.actor_kind  AS actor_kind,
	events.actor_id    AS actor_id,
	bindings.dimension AS dimension,
	bindings.revision  AS revision,
	argMinState(
		tuple(JSONHas(toJSONString(events.properties), bindings.dimension), JSONExtractString(toJSONString(events.properties), bindings.dimension)),
		tuple(events.timestamp, events.received_at, hex(SHA256(toJSONString(events.properties))))
	)                  AS first_state,
	min(events.timestamp)      AS first_at,
	max(events.retention_days) AS retention_days
FROM events
INNER JOIN (
	SELECT DISTINCT project_id, actor_kind, revision, event_name, dimension FROM actor_touch_bindings WHERE project_id IN (SELECT project_id FROM events)
) AS bindings
	ON events.project_id = bindings.project_id
	AND events.actor_kind = bindings.actor_kind
	AND events.event_name = bindings.event_name
WHERE events.actor_id != ''
GROUP BY events.project_id, events.actor_kind, events.actor_id, bindings.dimension, bindings.revision
