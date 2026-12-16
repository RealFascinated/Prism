-- One row per project, kind and month (yyyymm) once actor_day holds that month's retained history. Readers treat a kind as built only when every retained month is complete.
CREATE TABLE IF NOT EXISTS actor_day_backfill_progress
(
	project_id UUID,
	actor_kind LowCardinality(String),
	month      UInt32,
	state      Enum8('pending' = 1, 'complete' = 2),
	updated_at DateTime64(3, 'UTC') DEFAULT now64(3)
)
ENGINE = ReplacingMergeTree(updated_at)
ORDER BY (project_id, actor_kind, month);
