-- One row per project and received minute holding the events received in it, their newest received and event times and
-- the longest retention. The instance monitor reads liveness and trailing counts from this compact table instead of
-- scanning every event in the window. Rows expire with their events (their newest event timestamp plus the longest
-- retention), capped at the eight days the monitor looks back.
CREATE TABLE IF NOT EXISTS events_received_minute
(
	project_id      UUID,
	received_minute DateTime('UTC'),
	event_count     SimpleAggregateFunction(sum, UInt64),
	max_received_at SimpleAggregateFunction(max, DateTime64(3, 'UTC')),
	max_timestamp   SimpleAggregateFunction(max, DateTime64(3, 'UTC')),
	retention_days  SimpleAggregateFunction(max, UInt16)
)
ENGINE = AggregatingMergeTree
PARTITION BY toYYYYMM(received_minute)
ORDER BY (project_id, received_minute)
TTL least(max_timestamp + toIntervalDay(retention_days), received_minute + INTERVAL 8 DAY)
SETTINGS non_replicated_deduplication_window = 1000000, ttl_only_drop_parts = 0;
