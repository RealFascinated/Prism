-- The event names each kind's published rules count as activity, one row per name and revision. An empty event_name stands for every event, the activity of a kind whose rules list none. The newest revision of a name decides whether it is active.
CREATE TABLE IF NOT EXISTS actor_activity_names
(
	project_id UUID,
	actor_kind LowCardinality(String),
	event_name LowCardinality(String),
	revision   UInt64,
	active     UInt8
)
ENGINE = ReplacingMergeTree(revision)
ORDER BY (project_id, actor_kind, event_name);
