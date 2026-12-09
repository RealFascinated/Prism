-- Hourly rollup target. value_min/value_max are Nullable: only valid where value_count > 0.
CREATE TABLE IF NOT EXISTS events_hourly
(
	project_id     UUID,
	event_name     LowCardinality(String),
	hour           DateTime('UTC'),
	event_count    SimpleAggregateFunction(sum, UInt64),
	value_count    SimpleAggregateFunction(sum, UInt64),
	value_sum      SimpleAggregateFunction(sum, Float64),
	value_min      SimpleAggregateFunction(min, Nullable(Float64)),
	value_max      SimpleAggregateFunction(max, Nullable(Float64)),
	retention_days SimpleAggregateFunction(max, UInt16),
	CONSTRAINT retention_days_positive CHECK retention_days > 0
)
ENGINE = AggregatingMergeTree
PARTITION BY toYYYYMM(hour)
ORDER BY (project_id, event_name, hour)
TTL hour + toIntervalDay(retention_days)
SETTINGS ttl_only_drop_parts = 0;
