-- One row per (project, metric, label set). Every ingest batch writes a row per series it touched and background merges
-- combine them: first_seen keeps the earliest, last_seen the latest. `fingerprint` is the first 8 bytes of the SHA-256
-- of the metric name and its labels sorted by key (see MetricFingerprints). A series with no sample for the raw
-- retention period expires; the TTL is re-applied from prism.metrics.raw-retention-days on startup.
CREATE TABLE IF NOT EXISTS metric_series
(
	project_id  UUID,
	metric      LowCardinality(String),
	fingerprint UInt64,
	kind        SimpleAggregateFunction(any, Enum8('counter' = 1, 'gauge' = 2, 'histogram' = 3)),
	labels      SimpleAggregateFunction(any, Map(String, String)) CODEC(ZSTD(5)),
	first_seen  SimpleAggregateFunction(min, DateTime64(3, 'UTC')),
	last_seen   SimpleAggregateFunction(max, DateTime64(3, 'UTC'))
)
ENGINE = AggregatingMergeTree
ORDER BY (project_id, metric, fingerprint)
TTL last_seen + toIntervalDay(14);
