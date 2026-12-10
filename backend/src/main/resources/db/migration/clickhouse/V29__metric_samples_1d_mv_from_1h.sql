-- Feeds metric_samples_1d from metric_samples_1h, so each insert into metric_samples fires one view instead of three.
CREATE MATERIALIZED VIEW IF NOT EXISTS metric_samples_1d_mv TO metric_samples_1d AS
SELECT
	project_id,
	metric,
	fingerprint,
	toDateTime(toStartOfDay(start), 'UTC') AS start,
	sum(value_sum)                   AS value_sum,
	sum(observation_count)           AS observation_count,
	sum(zero_observations)           AS zero_observations,
	sum(window_seconds)              AS window_seconds,
	min(value_min)                   AS value_min,
	max(value_max)                   AS value_max,
	argMaxMergeState(value_last)     AS value_last
FROM metric_samples_1h
GROUP BY project_id, metric, fingerprint, start
;
