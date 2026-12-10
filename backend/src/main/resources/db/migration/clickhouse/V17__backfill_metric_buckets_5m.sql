-- Fills metric_buckets_5m from the raw buckets that exist when this migration runs. It does nothing when the rollup already has rows, so a repeat cannot count twice. Later inserts come through metric_buckets_5m_mv.
INSERT INTO metric_buckets_5m
SELECT
	project_id,
	metric,
	fingerprint,
	toDateTime(toStartOfInterval(timestamp, INTERVAL 5 MINUTE), 'UTC') AS start,
	idx,
	sum(count) AS observations
FROM metric_buckets
WHERE (SELECT count() FROM metric_buckets_5m) = 0
GROUP BY project_id, metric, fingerprint, start, idx
;
