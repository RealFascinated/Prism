-- Metric samples rolled up to 5 minute windows, one row per (project, metric, series, window start). Rows with the same key
-- combine when parts merge: sums add, min and max keep the extreme, `value_last` keeps the reading with the latest
-- timestamp (read it with argMaxMerge). `window_seconds` adds up the seconds the points cover. Fed by
-- metric_samples_5m_mv from every insert into metric_samples, independently of the other rollups. Kept 90 days; the TTL is re-applied from prism.metrics on startup.
CREATE TABLE IF NOT EXISTS metric_samples_5m
(
	project_id        UUID,
	metric            LowCardinality(String),
	fingerprint       UInt64 CODEC(Delta, ZSTD),
	start             DateTime('UTC') CODEC(Delta, ZSTD),
	value_sum         SimpleAggregateFunction(sum, Float64) CODEC(Gorilla, ZSTD),
	observation_count SimpleAggregateFunction(sum, UInt64) CODEC(ZSTD),
	zero_observations SimpleAggregateFunction(sum, UInt64) CODEC(ZSTD),
	window_seconds    SimpleAggregateFunction(sum, Float64) CODEC(Gorilla, ZSTD),
	value_min         SimpleAggregateFunction(min, Float64) CODEC(Gorilla, ZSTD),
	value_max         SimpleAggregateFunction(max, Float64) CODEC(Gorilla, ZSTD),
	value_last        AggregateFunction(argMax, Float64, DateTime64(3, 'UTC'))
)
ENGINE = AggregatingMergeTree
PARTITION BY toYYYYMMDD(start)
ORDER BY (project_id, metric, fingerprint, start)
TTL start + toIntervalDay(90)
SETTINGS ttl_only_drop_parts = 1;
