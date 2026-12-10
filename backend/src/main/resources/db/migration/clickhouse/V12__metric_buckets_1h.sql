-- The histogram buckets of metric_buckets rolled up to 1 hour windows: `idx` is the same bucket index and `observations`
-- the number of observations in it. Rows with the same key add up when parts merge, so always read with
-- sum(observations). Fed by metric_buckets_1h_mv from every insert into metric_buckets. Kept 400 days; the TTL is re-applied from prism.metrics on startup.
CREATE TABLE IF NOT EXISTS metric_buckets_1h
(
	project_id   UUID,
	metric       LowCardinality(String),
	fingerprint  UInt64 CODEC(Delta, ZSTD),
	start        DateTime('UTC') CODEC(Delta, ZSTD),
	idx          Int32 CODEC(ZSTD),
	observations UInt64 CODEC(ZSTD)
)
ENGINE = SummingMergeTree
PARTITION BY toYYYYMM(start)
ORDER BY (project_id, metric, fingerprint, start, idx)
TTL start + toIntervalDay(400)
SETTINGS ttl_only_drop_parts = 1;
