-- Fills metric_samples_1h from the raw samples that exist when this migration runs. It does nothing when the rollup already has rows, so a repeat cannot count twice. Later inserts come through metric_samples_1h_mv.
INSERT INTO metric_samples_1h
SELECT
	project_id,
	metric,
	fingerprint,
	toDateTime(toStartOfHour(timestamp), 'UTC') AS start,
	sum(value)                    AS value_sum,
	sum(count)                    AS observation_count,
	sum(zero_count)               AS zero_observations,
	sum(duration_ms) / 1000       AS window_seconds,
	min(min)                      AS value_min,
	max(max)                      AS value_max,
	argMaxState(value, timestamp) AS value_last
FROM metric_samples
WHERE (SELECT count() FROM metric_samples_1h) = 0
GROUP BY project_id, metric, fingerprint, start
;
