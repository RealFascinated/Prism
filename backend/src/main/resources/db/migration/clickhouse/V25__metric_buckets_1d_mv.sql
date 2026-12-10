-- Feeds metric_buckets_1d from every insert into metric_buckets.
CREATE MATERIALIZED VIEW IF NOT EXISTS metric_buckets_1d_mv TO metric_buckets_1d AS
SELECT
	project_id,
	metric,
	fingerprint,
	toDateTime(toStartOfDay(timestamp), 'UTC') AS start,
	idx,
	sum(count) AS observations
FROM metric_buckets
GROUP BY project_id, metric, fingerprint, start, idx
;
