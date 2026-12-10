-- Feeds metric_samples_1h from metric_samples_5m, so each insert into metric_samples fires one view instead of three.
CREATE MATERIALIZED VIEW IF NOT EXISTS metric_samples_1h_mv TO metric_samples_1h AS
SELECT
	project_id,
	metric,
	fingerprint,
	toDateTime(toStartOfHour(start), 'UTC') AS start,
	sum(value_sum)                   AS value_sum,
	sum(observation_count)           AS observation_count,
	sum(zero_observations)           AS zero_observations,
	sum(window_seconds)              AS window_seconds,
	min(value_min)                   AS value_min,
	max(value_max)                   AS value_max,
	argMaxMergeState(value_last)     AS value_last
FROM metric_samples_5m
GROUP BY project_id, metric, fingerprint, start
;
