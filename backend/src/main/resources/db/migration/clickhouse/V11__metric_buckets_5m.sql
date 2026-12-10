-- The histogram buckets of metric_buckets rolled up to 5 minute windows: `idx` is the same bucket index and `observations`
-- the number of observations in it. Rows with the same key add up when parts merge, so always read with
-- sum(observations). Fed by metric_buckets_5m_mv from every insert into metric_buckets. Kept 90 days; the TTL is re-applied from prism.metrics on startup.
CREATE TABLE IF NOT EXISTS metric_buckets_5m
(
	project_id   UUID,
	metric       LowCardinality(String),
	fingerprint  UInt64 CODEC(Delta, ZSTD),
	start        DateTime('UTC') CODEC(Delta, ZSTD),
	idx          Int32 CODEC(ZSTD),
	observations UInt64 CODEC(ZSTD)
)
ENGINE = SummingMergeTree
PARTITION BY toYYYYMMDD(start)
ORDER BY (project_id, metric, fingerprint, start, idx)
TTL start + toIntervalDay(90)
SETTINGS ttl_only_drop_parts = 1;
