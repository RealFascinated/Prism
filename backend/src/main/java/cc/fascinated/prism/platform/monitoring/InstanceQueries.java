package cc.fascinated.prism.platform.monitoring;

/**
 * Every statement the instance collectors run, named and parameterised, so no collector builds SQL from strings.
 * <p>
 * The ClickHouse statements that read the events table are written to stay cheap: counts and extremes come from part
 * metadata, everything else reads {@code events_hourly}, and the one figure that needs the events themselves reads a
 * bounded sample.
 */
final class InstanceQueries {

	/** Stored events and the newest event time; both are answered from part metadata. */
	static final String EVENTS_STORED = """
		SELECT count() AS stored, dateDiff('millisecond', max(timestamp), now64(3)) AS latest_age_ms
		FROM events""";

	/** Events of the previous and the current hourly bucket, from the rollup. */
	static final String EVENTS_LAST_HOUR = """
		SELECT sum(event_count) AS events
		FROM events_hourly
		WHERE hour >= toStartOfHour(now() - INTERVAL 1 HOUR)""";

	/** Events of the last 24 hourly buckets, from the rollup. */
	static final String EVENTS_LAST_DAY = """
		SELECT sum(event_count) AS events
		FROM events_hourly
		WHERE hour >= toStartOfHour(now() - INTERVAL 24 HOUR)""";

	/** Projects that sent events and distinct project and event name pairs over the last 7 days, from the rollup. */
	static final String EVENTS_WEEK_SHAPE = """
		SELECT uniqExact(project_id) AS projects, uniqExact(project_id, event_name) AS event_types
		FROM events_hourly
		WHERE hour >= toStartOfHour(now() - INTERVAL 7 DAY)""";

	/** Mean property count over a bounded sample of events of the last 7 days; parameter {@code sampleSize}. */
	static final String EVENTS_PROPERTIES_PER_EVENT = """
		SELECT avg(length(JSONAllPaths(properties))) AS properties_per_event
		FROM (
			SELECT properties FROM events WHERE timestamp >= now() - INTERVAL 7 DAY LIMIT {sampleSize:UInt32}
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

	/** Size and part count of the active parts of one table on each disk; parameter {@code table}. */
	static final String TABLE_STORAGE_BY_DISK = """
		SELECT disk_name AS disk, sum(bytes_on_disk) AS bytes, count() AS parts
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

	/** Current gauges of the server. */
	static final String SERVER_METRICS = """
		SELECT metric AS name, toFloat64(value) AS value
		FROM system.metrics
		WHERE metric IN ('Query', 'MemoryTracking', 'PendingAsyncInsert', 'Merge')""";

	/** Counters since the server started. */
	static final String SERVER_EVENTS = """
		SELECT event AS name, toFloat64(value) AS value
		FROM system.events
		WHERE event IN ('FailedInsertQuery', 'FailedSelectQuery')""";

	/**
	 * CPU milliseconds of every ClickHouse thread (queries, merges and other background work) since the server started.
	 * Unlike the OS-wide asynchronous metrics, other processes on the host do not count.
	 */
	static final String SERVER_CPU_EVENTS = """
		SELECT 'CpuTimeMs' AS name, toFloat64(sum(value)) / 1000 AS value
		FROM system.events
		WHERE event IN ('UserTimeMicroseconds', 'SystemTimeMicroseconds')""";

	/** Values the server computes in the background: uptime. */
	static final String SERVER_ASYNCHRONOUS_METRICS = """
		SELECT metric AS name, toFloat64(value) AS value
		FROM system.asynchronous_metrics
		WHERE metric = 'Uptime'""";

	/**
	 * CPU milliseconds of the statements Prism ran in the window, per {@code log_comment}; parameters {@code from}
	 * (exclusive) and {@code to} (inclusive) are Unix seconds, and {@code comments} the log comments to sum.
	 */
	static final String CPU_BY_LOG_COMMENT = """
		SELECT log_comment AS name,
			toFloat64(sum(ProfileEvents['UserTimeMicroseconds'] + ProfileEvents['SystemTimeMicroseconds'])) / 1000 AS value
		FROM system.query_log
		WHERE type = 'QueryFinish' AND log_comment IN {comments:Array(String)}
			AND event_time > toDateTime({from:UInt32}) AND event_time <= toDateTime({to:UInt32})
		GROUP BY log_comment""";

	/** Connections of Prism's own database. */
	static final String POSTGRES_CONNECTIONS = """
		SELECT count(*) FILTER (WHERE state = 'active') AS active, count(*) AS total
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
