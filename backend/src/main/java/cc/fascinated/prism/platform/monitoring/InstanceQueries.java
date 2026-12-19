package cc.fascinated.prism.platform.monitoring;

/**
 * Every statement the instance collectors run, named and parameterised, so no collector builds SQL from strings.
 * <p>
 * The ClickHouse statements that read the events table are written to stay cheap: the stored count comes from part
 * metadata, the trailing windows read whole minutes from {@code events_received_minute} and only the two partial edge
 * minutes from {@code events}, the shape figures read {@code events_hourly}, and the one figure that needs the
 * properties reads a bounded hash sample.
 */
final class InstanceQueries {

	/** Stored events; answered from part metadata. */
	static final String EVENTS_STORED = "SELECT count() AS stored FROM events";

	/**
	 * Whether the newest event arrived in the last 7 days, its age by the time the server received it, and the exact
	 * count received in the trailing hour. Whole minutes come from the compact {@code events_received_minute} rollup;
	 * only the partial minutes at the start and end of the hour read {@code events}. The age is only meaningful when
	 * {@code recent} is above zero. The received time is the server's own clock, unlike the client's {@code timestamp}.
	 */
	static final String EVENTS_LATEST = """
		WITH now64(3) AS now_ts, toStartOfMinute(now_ts) AS now_minute,
			toStartOfMinute(now_ts - INTERVAL 1 HOUR) AS hour_minute
		SELECT if(ifNull(latest.max_received_at, toDateTime64(0, 3)) >= now_ts - INTERVAL 7 DAY, 1, 0) AS recent,
			dateDiff('millisecond', ifNull(latest.max_received_at, now_ts), now_ts) AS latest_age_ms,
			hour_rollup.events + hour_start_edge.events + hour_end_edge.events AS events
		FROM (SELECT max(max_received_at) AS max_received_at FROM events_received_minute) AS latest,
			(SELECT sum(event_count) AS events FROM events_received_minute
				WHERE received_minute > hour_minute AND received_minute < now_minute) AS hour_rollup,
			(SELECT count() AS events FROM events
				WHERE received_at >= now_ts - INTERVAL 1 HOUR AND received_at < hour_minute + INTERVAL 1 MINUTE)
				AS hour_start_edge,
			(SELECT count() AS events FROM events
				WHERE received_at >= now_minute AND received_at <= now_ts) AS hour_end_edge""";

	/**
	 * Events received in the trailing 24 hours, with whole minutes from {@code events_received_minute} and only the two
	 * partial edge minutes from {@code events}.
	 */
	static final String EVENTS_LAST_DAY = """
		WITH now64(3) AS now_ts, toStartOfMinute(now_ts) AS now_minute,
			toStartOfMinute(now_ts - INTERVAL 24 HOUR) AS day_minute
		SELECT day_rollup.events + day_start_edge.events + day_end_edge.events AS events
		FROM (SELECT sum(event_count) AS events FROM events_received_minute
				WHERE received_minute > day_minute AND received_minute < now_minute) AS day_rollup,
			(SELECT count() AS events FROM events
				WHERE received_at >= now_ts - INTERVAL 24 HOUR AND received_at < day_minute + INTERVAL 1 MINUTE)
				AS day_start_edge,
			(SELECT count() AS events FROM events
				WHERE received_at >= now_minute AND received_at <= now_ts) AS day_end_edge""";

	/** Projects that sent events and distinct event names over the last 7 days, from the rollup. */
	static final String EVENTS_WEEK_SHAPE = """
		SELECT uniqExact(project_id) AS projects, uniqExact(event_name) AS event_types
		FROM events_hourly
		WHERE hour >= toStartOfHour(now() - INTERVAL 7 DAY)""";

	/**
	 * Mean number of top-level properties per event over a hash sample of the events received in the last 24 hours;
	 * parameters {@code sampleModulus} (one event in that many is sampled) and {@code sampleLimit} (a hard cap).
	 * Nested paths count once, under their top-level key.
	 */
	static final String EVENTS_PROPERTIES_PER_EVENT = """
		SELECT avg(length(arrayDistinct(arrayMap((path) -> splitByChar('.', path)[1], JSONAllPaths(properties)))))
			AS properties_per_event
		FROM (
			SELECT properties FROM events
			WHERE received_at >= now64(3) - INTERVAL 24 HOUR
				AND cityHash64(project_id, timestamp, actor_id, event_name) % {sampleModulus:UInt32} = 0
			LIMIT {sampleLimit:UInt32}
		)""";

	/** Size of the active parts of one table; parameter {@code table}. */
	static final String TABLE_STORAGE = """
		SELECT sum(bytes_on_disk) AS disk_bytes, sum(data_uncompressed_bytes) AS uncompressed_bytes,
			sum(rows) AS stored_rows, count() AS parts
		FROM system.parts
		WHERE active AND database = currentDatabase() AND table = {table:String}""";

	/** Space of the default disk. */
	static final String DISK_SPACE = """
		SELECT free_space, total_space
		FROM system.disks
		WHERE name = 'default'""";

	/** Space of every disk, for tiered storage. */
	static final String DISKS_SPACE = """
		SELECT name AS disk, toFloat64(free_space) AS free_space, toFloat64(total_space) AS total_space
		FROM system.disks""";

	/** Size, uncompressed size, row count and part count of one table on each disk; parameter {@code table}. */
	static final String TABLE_STORAGE_BY_DISK = """
		SELECT disk_name AS disk, sum(bytes_on_disk) AS bytes, sum(data_uncompressed_bytes) AS uncompressed_bytes,
			sum(rows) AS stored_rows, count() AS parts
		FROM system.parts
		WHERE active AND database = currentDatabase() AND table = {table:String}
		GROUP BY disk_name""";

	/** Moves of parts that are running now. */
	static final String MOVES_RUNNING = "SELECT count() AS moves FROM system.moves";

	/** Gauges of the filesystem cache and the background move pool. */
	static final String TIERED_STORAGE_METRICS = """
		SELECT metric AS name, toFloat64(value) AS value
		FROM system.metrics
		WHERE metric IN ('FilesystemCacheSize', 'FilesystemCacheElements', 'BackgroundMovePoolTask')""";

	/** Counters of cache reads and S3 requests since the server started. */
	static final String TIERED_STORAGE_EVENTS = """
		SELECT event AS name, toFloat64(value) AS value
		FROM system.events
		WHERE event IN ('CachedReadBufferReadFromCacheBytes', 'CachedReadBufferReadFromSourceBytes',
			'S3ReadRequestsCount', 'S3WriteRequestsCount', 'S3ReadRequestsErrors', 'S3WriteRequestsErrors')""";

	/** Current gauges of the server; the running statements do not include this statement itself. */
	static final String SERVER_METRICS = """
		SELECT metric AS name, toFloat64(if(metric = 'Query', greatest(value - 1, 0), value)) AS value
		FROM system.metrics
		WHERE metric IN ('Query', 'MemoryTracking', 'PendingAsyncInsert', 'Merge')""";

	/**
	 * Failed query counters and CPU milliseconds of every ClickHouse thread (queries, merges and other background work)
	 * since the server started, read together. Unlike the OS-wide asynchronous metrics, other processes on the host do
	 * not count.
	 */
	static final String SERVER_EVENTS = """
		SELECT event AS name, toFloat64(value) AS value
		FROM system.events
		WHERE event IN ('FailedInsertQuery', 'FailedSelectQuery')
		UNION ALL
		SELECT 'CpuTimeMs' AS name, toFloat64(sum(value)) / 1000 AS value
		FROM system.events
		WHERE event IN ('UserTimeMicroseconds', 'SystemTimeMicroseconds')""";

	/** Values the server computes in the background: uptime. */
	static final String SERVER_ASYNCHRONOUS_METRICS = """
		SELECT metric AS name, toFloat64(value) AS value
		FROM system.asynchronous_metrics
		WHERE metric IN ('Uptime', 'CGroupMaxCPU', 'NumberOfLogicalCPUCores')""";

	/**
	 * CPU milliseconds of the statements Prism ran in the window, per {@code log_comment}; parameters {@code from}
	 * (exclusive) and {@code to} (inclusive) are Unix seconds, and {@code comments} the log comments to sum. The
	 * monitor's own statements carry another comment and never count.
	 */
	static final String CPU_BY_LOG_COMMENT = """
		SELECT log_comment AS name,
			toFloat64(sum(ProfileEvents['UserTimeMicroseconds'] + ProfileEvents['SystemTimeMicroseconds'])) / 1000 AS value
		FROM system.query_log
		WHERE type = 'QueryFinish' AND log_comment IN {comments:Array(String)}
			AND event_time > toDateTime({from:UInt32}) AND event_time <= toDateTime({to:UInt32})
		GROUP BY log_comment""";

	/** Connections of Prism's own database; the connection that runs this statement is not counted as active. */
	static final String POSTGRES_CONNECTIONS = """
		SELECT count(*) FILTER (WHERE state = 'active' AND pid <> pg_backend_pid()) AS active, count(*) AS total
		FROM pg_stat_activity
		WHERE datname = current_database()""";

	/** Size of Prism's own database. */
	static final String POSTGRES_SIZE = "SELECT pg_database_size(current_database()) AS bytes";

	/** State of the job queue; parameter {@code mailTask} is the name of the email task. */
	static final String JOBS = """
		SELECT
			count(*) FILTER (WHERE NOT picked AND execution_time <= now()) AS due,
			count(*) FILTER (WHERE picked) AS running,
			count(*) FILTER (WHERE consecutive_failures > 0) AS failed,
			COALESCE(EXTRACT(EPOCH FROM now() - min(execution_time) FILTER (WHERE NOT picked AND execution_time <= now())), 0)
				AS oldest_due_seconds,
			count(*) FILTER (WHERE task_name = :mailTask AND NOT picked) AS mail_queued,
			count(*) FILTER (WHERE task_name = :mailTask AND consecutive_failures > 0) AS mail_retrying
		FROM scheduled_tasks""";
}
