-- The non-empty histogram buckets of each point in metric_samples: `idx` is ceil(ln(v) / ln(1.02)) for an observation
-- v > 0, so a bucket holds values in (1.02^(idx-1), 1.02^idx]. Rows with the same key add up when parts merge, so always
-- read with sum(count). Partitioned and expired like metric_samples.
CREATE TABLE IF NOT EXISTS metric_buckets
(
	project_id  UUID,
	metric      LowCardinality(String),
	fingerprint UInt64 CODEC(Delta, ZSTD),
	timestamp   DateTime64(3, 'UTC') CODEC(Delta, ZSTD),
	idx         Int32 CODEC(ZSTD),
	count       UInt64 CODEC(ZSTD)
)
ENGINE = SummingMergeTree
PARTITION BY toYYYYMMDD(timestamp)
ORDER BY (project_id, metric, fingerprint, timestamp, idx)
TTL timestamp + toIntervalDay(14)
SETTINGS non_replicated_deduplication_window = 1000000, ttl_only_drop_parts = 1;
