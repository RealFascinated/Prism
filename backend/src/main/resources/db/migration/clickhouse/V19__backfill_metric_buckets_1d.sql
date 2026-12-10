-- Fills metric_buckets_1d from the raw buckets that exist when this migration runs. It does nothing when the rollup already has rows, so a repeat cannot count twice. Later inserts come through metric_buckets_1d_mv.
INSERT INTO metric_buckets_1d
SELECT
	project_id,
	metric,
	fingerprint,
	toDateTime(toStartOfDay(timestamp), 'UTC') AS start,
	idx,
	sum(count) AS observations
FROM metric_buckets
WHERE (SELECT count() FROM metric_buckets_1d) = 0
GROUP BY project_id, metric, fingerprint, start, idx
;
