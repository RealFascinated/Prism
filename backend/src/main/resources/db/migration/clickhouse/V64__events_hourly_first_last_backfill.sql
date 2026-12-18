-- Gives the rollup rows written before V62 their first and last event time. The rows carry zero counts and no value, so the counts, sums and extremes in the rollup are untouched: min and max are idempotent, and the rows of events written since V62 only repeat what the view already stored. Safe to run again. The deduplication of identical blocks is off so a repeat is not skipped, and the partition cap is lifted because one block spans every month of history.
INSERT INTO events_hourly (project_id, event_name, hour, event_count, value_count, value_sum, value_min, value_max, retention_days, first_at, last_at)
SETTINGS insert_deduplicate = 0, max_partitions_per_insert_block = 0
SELECT
	project_id,
	event_name,
	toStartOfHour(timestamp) AS hour,
	0,
	0,
	0,
	NULL,
	NULL,
	max(retention_days),
	min(timestamp),
	max(timestamp)
FROM events
GROUP BY project_id, event_name, hour
