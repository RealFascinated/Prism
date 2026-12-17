-- The first observed value of each first-touch dimension per actor and rules revision. The state holds the (present, value) pair of the earliest qualifying event, ordered by timestamp, receipt and payload digest, so a missing key and an empty value stay distinct. Unpartitioned: a key never spans parts that a time partition could split, and expiry is row-level through the TTL.
CREATE TABLE IF NOT EXISTS actor_first_touch
(
	project_id     UUID,
	actor_kind     LowCardinality(String),
	actor_id       String,
	dimension      LowCardinality(String),
	revision       UInt64,
	first_state    AggregateFunction(argMin, Tuple(UInt8, String), Tuple(DateTime64(3, 'UTC'), DateTime64(3, 'UTC'), String)),
	first_at       SimpleAggregateFunction(min, DateTime64(3, 'UTC')),
	retention_days SimpleAggregateFunction(max, UInt16)
)
ENGINE = AggregatingMergeTree
ORDER BY (project_id, actor_kind, actor_id, dimension, revision)
TTL toDateTime(first_at, 'UTC') + toIntervalDay(retention_days)
SETTINGS ttl_only_drop_parts = 0;
