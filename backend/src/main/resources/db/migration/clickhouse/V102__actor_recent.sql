-- The rows of actor_history that changed since the generation was made, complete and written anew with each published revision that changes them. For an actor with a row here a reader takes the newest one of the place instead of the row in actor_history. A row without days and sessions says that the actor is no longer known at the place. generation is the label the rows are published under: the next generation is made of actor_history and every row of the label before it, so it starts with a label nothing is written to any more.
CREATE TABLE IF NOT EXISTS actor_recent
(
	generation            UInt64,
	revision              UInt64,
	project_id            UUID,
	actor_kind            LowCardinality(String),
	scope                 Enum8('actor' = 1, 'partition' = 2, 'name' = 3),
	partition_key         String,
	own_partition         String,
	actor_id              String,
	oldest_ms             Int64,
	last_day              UInt16,
	days                  Array(UInt16) CODEC(ZSTD(1)),
	first_offsets         Array(UInt32) CODEC(ZSTD(1)),
	day_hours             Array(UInt32) CODEC(ZSTD(1)),
	day_streams           Array(UInt32) CODEC(ZSTD(1)),
	activity_days         Array(UInt16) CODEC(ZSTD(1)),
	entry_days            Array(UInt16) CODEC(ZSTD(1)),
	entry_counts          Array(UInt32) CODEC(ZSTD(1)),
	first_entry           UInt16,
	session_starts        Array(Int64) CODEC(Delta(8), ZSTD(1)),
	session_ends          Array(Int64) CODEC(Delta(8), ZSTD(1)),
	session_connected     Array(Int64) CODEC(Delta(8), ZSTD(1)),
	session_active        Array(Int64) CODEC(Delta(8), ZSTD(1)),
	session_streams       Array(LowCardinality(String)) CODEC(ZSTD(1)),
	session_flags         Array(UInt8) CODEC(ZSTD(1)),
	session_reasons       Array(Enum8('quit' = 1, 'next_join' = 2, 'idle' = 3, 'gap' = 4, 'pending' = 5, 'open' = 6)) CODEC(ZSTD(1)),
	session_range_counts  Array(UInt32) CODEC(ZSTD(1)),
	session_active_counts Array(UInt32) CODEC(ZSTD(1)),
	range_starts          Array(Int64) CODEC(Delta(8), ZSTD(1)),
	range_ends            Array(Int64) CODEC(Delta(8), ZSTD(1)),
	range_streams         Array(LowCardinality(String)) CODEC(ZSTD(1)),
	active_starts         Array(Int64) CODEC(Delta(8), ZSTD(1)),
	active_ends           Array(Int64) CODEC(Delta(8), ZSTD(1)),
	touched               Array(LowCardinality(String)) CODEC(ZSTD(1)),
	touch_times           Array(Int64) CODEC(Delta(8), ZSTD(1)),
	touches               Map(LowCardinality(String), String)
)
ENGINE = MergeTree
PARTITION BY generation
ORDER BY (project_id, actor_kind, scope, partition_key, actor_id, own_partition, revision)
SETTINGS index_granularity = 1024, auto_statistics_types = '';
