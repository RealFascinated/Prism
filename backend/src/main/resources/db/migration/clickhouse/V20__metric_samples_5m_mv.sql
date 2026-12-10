-- Feeds metric_samples_5m from every insert into metric_samples.
CREATE MATERIALIZED VIEW IF NOT EXISTS metric_samples_5m_mv TO metric_samples_5m AS
SELECT
	project_id,
	metric,
	fingerprint,
	toDateTime(toStartOfInterval(timestamp, INTERVAL 5 MINUTE), 'UTC') AS start,
	sum(value)                    AS value_sum,
	sum(count)                    AS observation_count,
	sum(zero_count)               AS zero_observations,
	sum(duration_ms) / 1000       AS window_seconds,
	min(min)                      AS value_min,
	max(max)                      AS value_max,
	argMaxState(value, timestamp) AS value_last
FROM metric_samples
GROUP BY project_id, metric, fingerprint, start
;
