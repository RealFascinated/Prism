-- Everything a query needs of one actor at one place, in one row, complete per generation: the days it was seen, its sessions in start order, their connected and active ranges and its first touches. Elements of days, first_offsets, day_hours and day_streams belong together, and so do those with the same prefix; the ranges of all sessions follow each other, session_range_counts and session_active_counts saying how many belong to each. first_offsets are milliseconds since the start of the day and day_hours has one bit per UTC hour. first_entry (65535 without one), touched and touches are the actor's own and the same in all of its rows; touch_times says when each of touched happened, in the rows of scope actor only. Session flags: 1 left-censored, 2 estimated end, 4 still connected. A session that is still open ends at the instant 4102444800000, counts as connected until then and has no active time here. oldest_ms is the oldest instant in the row, which tells when retention reaches it. last_day is the last day anything in the row reaches into: the rows are in its order, so a query over recent days skips every actor that was gone before them, and one about a single actor finds it by the index.
CREATE TABLE IF NOT EXISTS actor_history
(
	generation            UInt64,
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
	touches               Map(LowCardinality(String), String),
	INDEX actor actor_id TYPE bloom_filter(0.01) GRANULARITY 1
)
ENGINE = MergeTree
PARTITION BY generation
ORDER BY (project_id, actor_kind, scope, partition_key, last_day, actor_id, own_partition)
SETTINGS index_granularity = 1024, auto_statistics_types = '';
