-- One row per actor, kind, UTC day and event name with the earliest and latest timestamp and the longest retention. Duplicate rows merge to the same extrema, so writing a day twice is harmless.
CREATE TABLE IF NOT EXISTS actor_day
(
	project_id     UUID,
	actor_kind     LowCardinality(String),
	day            Date,
	event_name     LowCardinality(String),
	actor_id       String,
	first_at       SimpleAggregateFunction(min, DateTime64(3, 'UTC')),
	last_at        SimpleAggregateFunction(max, DateTime64(3, 'UTC')),
	retention_days SimpleAggregateFunction(max, UInt16)
)
ENGINE = AggregatingMergeTree
PARTITION BY toYYYYMM(day)
ORDER BY (project_id, actor_kind, day, event_name, actor_id)
TTL day + toIntervalDay(retention_days)
SETTINGS non_replicated_deduplication_window = 1000000, ttl_only_drop_parts = 0;
