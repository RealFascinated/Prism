-- Versioned session rows. Publication writes a row only when a session changes, at the revision it publishes; a superseded row is a tombstone. Readers keep the newest row per session key at or below their pinned revision. Plain MergeTree on purpose: no background merge may drop a version a pinned reader still needs.
CREATE TABLE IF NOT EXISTS actor_sessions
(
	project_id       UUID,
	actor_kind       LowCardinality(String),
	actor_id         String,
	scope            Enum8('actor' = 1, 'partition' = 2),
	partition_key    String,
	publish_revision UInt64,
	superseded       UInt8,
	started_at       DateTime64(3, 'UTC'),
	ended_at         DateTime64(3, 'UTC'),
	written_at       DateTime64(3, 'UTC'),
	connected_ranges Array(Tuple(UInt64, UInt64)),
	active_ranges    Array(Tuple(UInt64, UInt64)),
	active_ms        UInt64,
	close_reason     LowCardinality(String),
	left_censored    UInt8,
	estimated        UInt8,
	incomplete       UInt8,
	context          JSON,
	retention_days   UInt16,
	CONSTRAINT actor_sessions_ordered_bounds CHECK ended_at >= started_at
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(started_at)
ORDER BY (project_id, actor_kind, actor_id, scope, partition_key, started_at, publish_revision)
TTL started_at + toIntervalDay(retention_days)
SETTINGS ttl_only_drop_parts = 0;
