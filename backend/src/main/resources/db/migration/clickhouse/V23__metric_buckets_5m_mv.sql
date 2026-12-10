-- Feeds metric_buckets_5m from every insert into metric_buckets.
CREATE MATERIALIZED VIEW IF NOT EXISTS metric_buckets_5m_mv TO metric_buckets_5m AS
SELECT
	project_id,
	metric,
	fingerprint,
	toDateTime(toStartOfInterval(timestamp, INTERVAL 5 MINUTE), 'UTC') AS start,
	idx,
	sum(count) AS observations
FROM metric_buckets
GROUP BY project_id, metric, fingerprint, start, idx
;
