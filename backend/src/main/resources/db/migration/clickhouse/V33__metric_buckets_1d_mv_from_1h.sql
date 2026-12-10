-- Feeds metric_buckets_1d from metric_buckets_1h, so each insert into metric_buckets fires one view instead of three.
CREATE MATERIALIZED VIEW IF NOT EXISTS metric_buckets_1d_mv TO metric_buckets_1d AS
SELECT
	project_id,
	metric,
	fingerprint,
	toDateTime(toStartOfDay(start), 'UTC') AS start,
	idx,
	sum(observations) AS observations
FROM metric_buckets_1h
GROUP BY project_id, metric, fingerprint, start, idx
;
