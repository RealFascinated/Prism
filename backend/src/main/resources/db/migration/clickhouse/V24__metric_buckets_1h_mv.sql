-- Feeds metric_buckets_1h from every insert into metric_buckets.
CREATE MATERIALIZED VIEW IF NOT EXISTS metric_buckets_1h_mv TO metric_buckets_1h AS
SELECT
	project_id,
	metric,
	fingerprint,
	toDateTime(toStartOfHour(timestamp), 'UTC') AS start,
	idx,
	sum(count) AS observations
FROM metric_buckets
GROUP BY project_id, metric, fingerprint, start, idx
;
