-- The first-touch dimensions each kind records, one row per declared first-activity trigger and dimension at a rules revision. Holds rule metadata only, never actor IDs. The first-touch view joins to it, so a new dimension is a new row here and needs no change to any table.
CREATE TABLE IF NOT EXISTS actor_touch_bindings
(
	project_id UUID,
	actor_kind LowCardinality(String),
	revision   UInt64,
	event_name LowCardinality(String),
	dimension  LowCardinality(String)
)
ENGINE = MergeTree
ORDER BY (project_id, actor_kind, revision, event_name, dimension);
