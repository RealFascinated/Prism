-- Raw events. Properties live only in the native JSON column `properties`.
CREATE TABLE IF NOT EXISTS events
(
	project_id     UUID,
	event_name     LowCardinality(String),
	timestamp      DateTime64(3, 'UTC') CODEC(Delta, ZSTD),
	received_at    DateTime64(3, 'UTC') DEFAULT now64(3) CODEC(Delta, ZSTD),
	value          Nullable(Float64),
	actor_id       String DEFAULT '',
	retention_days UInt16,
	properties     JSON(max_dynamic_paths = 256, max_dynamic_types = 8),
	CONSTRAINT retention_days_positive CHECK retention_days > 0
)
ENGINE = MergeTree
PARTITION BY toYYYYMM(timestamp)
ORDER BY (project_id, toDate(timestamp), event_name, cityHash64(actor_id), timestamp)
TTL timestamp + toIntervalDay(retention_days)
SETTINGS non_replicated_deduplication_window = 1000000, ttl_only_drop_parts = 0;
