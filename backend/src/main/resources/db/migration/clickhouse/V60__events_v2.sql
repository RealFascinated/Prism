-- The events table in its target shape: sorted by project, event name and time, so a time window reads only the granules it matches, with ZSTD on the wide columns. The events rebuild task copies the history into it and swaps it in under the name `events`; a database without events takes it over at once.
CREATE TABLE IF NOT EXISTS events_v2
(
	project_id     UUID,
	event_name     LowCardinality(String),
	timestamp      DateTime64(3, 'UTC') CODEC(Delta(8), ZSTD(1)),
	received_at    DateTime64(3, 'UTC') DEFAULT now64(3) CODEC(Delta(8), ZSTD(1)),
	value          Nullable(Float64) CODEC(ZSTD(1)),
	actor_id       String DEFAULT '' CODEC(ZSTD(1)),
	actor_kind     LowCardinality(String) DEFAULT 'generic',
	retention_days UInt16,
	properties     JSON(max_dynamic_paths = 256, max_dynamic_types = 8) CODEC(ZSTD(1)),
	INDEX received_at_minmax received_at TYPE minmax GRANULARITY 1,
	INDEX actor_id_bloom actor_id TYPE bloom_filter(0.01) GRANULARITY 4,
	CONSTRAINT retention_days_positive CHECK retention_days > 0
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(timestamp)
ORDER BY (project_id, event_name, timestamp)
TTL timestamp + toIntervalDay(retention_days)
SETTINGS non_replicated_deduplication_window = 1000000, ttl_only_drop_parts = 0;
