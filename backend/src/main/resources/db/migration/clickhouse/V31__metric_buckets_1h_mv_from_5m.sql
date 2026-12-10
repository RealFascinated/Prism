-- Feeds metric_buckets_1h from metric_buckets_5m, so each insert into metric_buckets fires one view instead of three.
CREATE MATERIALIZED VIEW IF NOT EXISTS metric_buckets_1h_mv TO metric_buckets_1h AS
SELECT
	project_id,
	metric,
	fingerprint,
	toDateTime(toStartOfHour(start), 'UTC') AS start,
	idx,
	sum(observations) AS observations
FROM metric_buckets_5m
GROUP BY project_id, metric, fingerprint, start, idx
;
