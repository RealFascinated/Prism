-- One row per actor, kind, event name and received minute, holding the extremes of the receipts in it. Receipt scans
-- read this compact table instead of events, and the extremes answer range checks conservatively so no matching event
-- is missed. Merged rows keep the extrema. Expiry follows the newest event timestamp and its retention.
CREATE TABLE IF NOT EXISTS actor_receipts
(
	project_id      UUID,
	actor_kind      LowCardinality(String),
	received_minute DateTime('UTC'),
	actor_id        String,
	event_name      LowCardinality(String),
	min_received_at SimpleAggregateFunction(min, DateTime64(3, 'UTC')),
	max_received_at SimpleAggregateFunction(max, DateTime64(3, 'UTC')),
	min_timestamp   SimpleAggregateFunction(min, DateTime64(3, 'UTC')),
	max_timestamp   SimpleAggregateFunction(max, DateTime64(3, 'UTC')),
	retention_days  SimpleAggregateFunction(max, UInt16)
)
ENGINE = AggregatingMergeTree
PARTITION BY toYYYYMM(received_minute)
ORDER BY (project_id, actor_kind, received_minute, event_name, actor_id)
TTL toDateTime(max_timestamp, 'UTC') + toIntervalDay(retention_days)
SETTINGS ttl_only_drop_parts = 0;
