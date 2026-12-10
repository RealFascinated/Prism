-- One row per reported point: a counter increase, a gauge reading or a histogram, over the window that ends at
-- `timestamp` and lasts `duration_ms`. `value` is the increase (counter), the last reading (gauge) or the sum of the
-- observations (histogram). `count`, `min` and `max` describe the observations in the window (a counter or gauge is a
-- single observation: count 1, min = max = value); `zero_count` is the histogram observations that were <= 0. The
-- histogram buckets of the same point are in metric_buckets. Partitioned by day so the TTL drops whole parts; the TTL is
-- re-applied from prism.metrics.raw-retention-days on startup.
CREATE TABLE IF NOT EXISTS metric_samples
(
	project_id  UUID,
	metric      LowCardinality(String),
	fingerprint UInt64 CODEC(Delta, ZSTD),
	timestamp   DateTime64(3, 'UTC') CODEC(Delta, ZSTD),
	duration_ms UInt32 CODEC(ZSTD),
	value       Float64 CODEC(Gorilla, ZSTD),
	count       UInt64 CODEC(ZSTD),
	zero_count  UInt64 CODEC(ZSTD),
	min         Float64 CODEC(Gorilla, ZSTD),
	max         Float64 CODEC(Gorilla, ZSTD)
)
ENGINE = MergeTree
PARTITION BY toYYYYMMDD(timestamp)
ORDER BY (project_id, metric, fingerprint, timestamp)
TTL timestamp + toIntervalDay(14)
SETTINGS non_replicated_deduplication_window = 1000000, ttl_only_drop_parts = 1;
