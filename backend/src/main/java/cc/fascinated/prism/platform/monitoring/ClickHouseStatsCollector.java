package cc.fascinated.prism.platform.monitoring;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.analytics.query.service.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Reads the health of ClickHouse and the size of the events table: event counts, disk use and the server's own
 * figures as gauges, and its failure, cache, S3 and CPU totals as counters (the CPU time of the whole ClickHouse process, background work included).
 * <p>
 * The cheap figures are read on every call. The aggregates that look into the events table (24 hour count, properties
 * per event, projects, event types) are read at most once per {@code prism.metrics.slow-interval} and their last
 * values are published again in between, so a panel always finds a recent sample and ClickHouse is not asked often.
 * Each group of figures fails alone: a failing statement is logged as an error, its figures are left out and a
 * {@code monitoring_read_failures} counter point labelled with the group tells a failure from a zero.
 * <p>
 * The tiered storage figures (per disk space and data, cache, moves and S3 traffic) are only read when
 * {@code prism.clickhouse.storage-policy} is set. S3 and cache figures, like the failed insert and select counts, are published as counter points with
 * the growth since the previous sample; the first sample after a start and a ClickHouse restart publish nothing for
 * them. The CPU time of Prism's own queries and inserts is read from the query log the same way, as the
 * growth since the previous sample, as counter points; the first sample after a start publishes nothing for it.
 */
@Component
public class ClickHouseStatsCollector implements PointCollector {

	private static final Logger LOGGER = LoggerFactory.getLogger(ClickHouseStatsCollector.class);

	static final String EVENTS_TABLE = "events";
	static final int PROPERTY_SAMPLE_SIZE = 10_000;
	static final int PROPERTY_SAMPLE_LIMIT = 2 * PROPERTY_SAMPLE_SIZE;
	static final String MONITOR_LOG_COMMENT = "prism-monitor";
	static final Duration QUERY_LOG_LAG = Duration.ofSeconds(15);
	private static final int HOURS_PER_DAY = 24;
	private static final Map<String, String> MONITOR_SETTINGS = Map.of("log_comment", MONITOR_LOG_COMMENT);

	static final Map<String, String> SERVER_METRIC_EVENTS = Map.of(
		"Query", "clickhouse_queries_running",
		"MemoryTracking", "clickhouse_memory_tracked_bytes",
		"PendingAsyncInsert", "clickhouse_async_insert_queue",
		"Merge", "clickhouse_merges_running");
	static final Map<String, String> SERVER_COUNTER_EVENTS = Map.of(
		"FailedInsertQuery", "clickhouse_failed_inserts",
		"FailedSelectQuery", "clickhouse_failed_selects");
	static final Map<String, String> SERVER_CPU_EVENTS = Map.of("CpuTimeMs", "clickhouse_cpu_percent");
	static final Map<String, String> CPU_MS_EVENTS = Map.of(
		ClickHouseQuerySettings.QUERY_LOG_COMMENT, "clickhouse_query_cpu_percent",
		ClickHouseQuerySettings.INGEST_LOG_COMMENT, "clickhouse_ingest_cpu_percent");

	static final Map<String, String> TIERED_METRIC_EVENTS = Map.of(
		"FilesystemCacheSize", "clickhouse_cache_bytes",
		"FilesystemCacheElements", "clickhouse_cache_elements",
		"BackgroundMovePoolTask", "clickhouse_move_pool_tasks");
	static final Map<String, String> TIERED_COUNTER_EVENTS = Map.of(
		"CachedReadBufferReadFromCacheBytes", "clickhouse_cache_read_bytes",
		"CachedReadBufferReadFromSourceBytes", "clickhouse_source_read_bytes",
		"S3ReadRequestsCount", "clickhouse_s3_read_requests",
		"S3WriteRequestsCount", "clickhouse_s3_write_requests",
		"S3ReadRequestsErrors", "clickhouse_s3_read_errors",
		"S3WriteRequestsErrors", "clickhouse_s3_write_errors");

	private final QueryRunner queryRunner;
	private final boolean tieredStorage;
	private final StagedValue<Map<String, Double>> tieredBaselines = new StagedValue<>(Map.of());
	private final StagedValue<Map<String, Double>> serverBaselines = new StagedValue<>(Map.of());
	private volatile double cpuCores = Runtime.getRuntime().availableProcessors();
	private final StagedValue<Map<String, Double>> cpuBaselines = new StagedValue<>(Map.of());
	private final StagedValue<Instant> cpuCursor = new StagedValue<>(null);
	private final Duration slowInterval;
	private List<ValidatedMetric> slowFigures = List.of();
	private Instant slowFiguresReadAt = Instant.EPOCH;
	private final List<String> failedReads = new ArrayList<>();

	public ClickHouseStatsCollector(QueryRunner queryRunner, MonitoringProperties properties,
		ClickHouseProperties clickHouseProperties) {
		this.queryRunner = queryRunner;
		this.tieredStorage = !clickHouseProperties.storagePolicy().isEmpty();
		this.slowInterval = properties.slowInterval();
	}

	/**
	 * Reads every figure, running the costly ones only when the slow interval has passed.
	 *
	 * @param points the batch to add the gauges to; figures that could not be read are missing, and are read again on
	 *               the next call
	 */
	@Override
	public synchronized void collect(MetricPoints points) {
		collectEvents(points);
		if (tieredStorage) {
			collectTieredStorage(points);
		} else {
			collectStorage(points);
		}
		collectServer(points);
		Instant now = points.end();
		if (slowFigures.isEmpty() || !now.isBefore(slowFiguresReadAt.plus(slowInterval))) {
			MetricPoints fresh = new MetricPoints(points.start(), points.end());
			readSlowFigures(fresh);
			slowFigures = fresh.points();
			slowFiguresReadAt = now;
		}
		points.repeat(slowFigures);
		failedReads.forEach(points::readFailed);
		failedReads.clear();
	}

	@Override
	public synchronized void rollback() {
		tieredBaselines.rollback();
		serverBaselines.rollback();
		cpuBaselines.rollback();
		cpuCursor.rollback();
	}

	private void collectEvents(MetricPoints points) {
		readOne("events", InstanceQueries.EVENTS_STORED, Map.of())
			.ifPresent((row) -> points.gauge("events_stored", row.getLong("stored")));
		readOne("latest event", InstanceQueries.EVENTS_LATEST, Map.of()).ifPresent((row) -> {
			if (row.getLong("recent") > 0) {
				points.gauge("events_latest_age_seconds", Math.max(0, row.getLong("latest_age_ms")) / 1000.0);
			}
			points.gauge("events_last_hour", row.getDouble("events"));
		});
	}

	private void collectStorage(MetricPoints points) {
		readOne("storage", InstanceQueries.TABLE_STORAGE, Map.of("table", EVENTS_TABLE)).ifPresent((row) ->
			publishStorageTotals(points, row.getDouble("disk_bytes"), row.getDouble("uncompressed_bytes"),
				row.getDouble("stored_rows"), row.getDouble("parts")));
		readOne("disk space", InstanceQueries.DISK_SPACE, Map.of()).ifPresent((row) -> {
			points.gauge("storage_disk_free_bytes", row.getDouble("free_space"));
			points.gauge("storage_disk_total_bytes", row.getDouble("total_space"));
		});
	}

	private static void publishStorageTotals(MetricPoints points, double disk, double uncompressed, double storedRows,
		double parts) {
		points.gauge("storage_disk_bytes", disk);
		points.gauge("storage_uncompressed_bytes", uncompressed);
		points.gauge("storage_parts", parts);
		if (disk > 0) {
			points.gauge("storage_compression_ratio", uncompressed / disk);
		}
		if (storedRows > 0) {
			points.gauge("storage_bytes_per_event", disk / storedRows);
		}
	}

	private void collectTieredStorage(MetricPoints points) {
		try {
			for (ClickHouseRow row : queryRunner.run(InstanceQueries.DISKS_SPACE, Map.of(), MONITOR_SETTINGS)) {
				Map<String, String> disk = Map.of("disk", row.getString("disk"));
				double free = row.getDouble("free_space");
				double total = row.getDouble("total_space");
				points.gauge("clickhouse_disk_free_bytes", free, disk);
				points.gauge("clickhouse_disk_total_bytes", total, disk);
				if (total > 0) {
					points.gauge("clickhouse_disk_free_ratio", free / total, disk);
				}
				if ("default".equals(row.getString("disk"))) {
					points.gauge("storage_disk_free_bytes", free);
					points.gauge("storage_disk_total_bytes", total);
				}
			}
		} catch (RuntimeException exception) {
			failed("disk space", exception);
		}
		try {
			double diskBytes = 0;
			double uncompressedBytes = 0;
			double storedRows = 0;
			double parts = 0;
			for (ClickHouseRow row : queryRunner.run(InstanceQueries.TABLE_STORAGE_BY_DISK,
				Map.of("table", EVENTS_TABLE), MONITOR_SETTINGS)) {
				Map<String, String> disk = Map.of("disk", row.getString("disk"));
				double bytes = row.getDouble("bytes");
				double diskParts = row.getDouble("parts");
				diskBytes += bytes;
				uncompressedBytes += row.getDouble("uncompressed_bytes");
				storedRows += row.getDouble("stored_rows");
				parts += diskParts;
				points.gauge("clickhouse_tier_data_bytes", bytes, disk);
				points.gauge("clickhouse_tier_parts", diskParts, disk);
			}
			publishStorageTotals(points, diskBytes, uncompressedBytes, storedRows, parts);
		} catch (RuntimeException exception) {
			failed("data per disk", exception);
		}
		readOne("moves", InstanceQueries.MOVES_RUNNING, Map.of())
			.ifPresent((row) -> points.gauge("clickhouse_moves_running", row.getDouble("moves")));
		named(points, "tiered storage metrics", InstanceQueries.TIERED_STORAGE_METRICS, TIERED_METRIC_EVENTS);
		collectCounterGrowth(points);
	}

	private void collectCounterGrowth(MetricPoints points) {
		publishGrowth(points, "tiered storage counters", InstanceQueries.TIERED_STORAGE_EVENTS, TIERED_COUNTER_EVENTS,
			tieredBaselines);
	}

	/**
	 * Publishes the growth of ClickHouse's lifetime counters since the previous sample as counter points. The first
	 * sample, and a sample where a total went down because ClickHouse restarted, publish nothing for that counter but
	 * still become the new baseline. A failed read leaves the baseline alone.
	 */
	private void publishGrowth(MetricPoints points, String what, String sql, Map<String, String> eventNames,
		StagedValue<Map<String, Double>> baselines) {
		Optional<Map<String, Double>> counters = readNamed(what, sql, Map.of());
		if (counters.isEmpty()) {
			return;
		}
		publishGrowth(points, counters.get(), eventNames, baselines, 1.0);
	}

	private static void publishGrowth(MetricPoints points, Map<String, Double> counters,
		Map<String, String> eventNames, StagedValue<Map<String, Double>> baselines, double scale) {
		Map<String, Double> previous = baselines.staged();
		Map<String, Double> current = new HashMap<>();
		eventNames.forEach((name, metricName) -> {
			double total = counters.getOrDefault(name, 0.0);
			current.put(name, total);
			if (previous.containsKey(name) && total >= previous.get(name)) {
				points.counter(metricName, (total - previous.get(name)) * scale, Map.of());
			}
		});
		baselines.stage(current, points::onCommit);
	}

	/**
	 * The share of the server's CPU one millisecond of CPU time is. The CPU metrics are published as counters of
	 * percent-seconds, so a rate per second of them reads directly as percent of the server's cores. Uses the cores the
	 * server reports (its cgroup limit when set), and this host's count until it has reported them.
	 */
	private double cpuPercentPerMillisecond() {
		return 100.0 / (1000.0 * cpuCores);
	}

	private void collectServer(MetricPoints points) {
		named(points, "server metrics", InstanceQueries.SERVER_METRICS, SERVER_METRIC_EVENTS);
		readNamed("server uptime and CPU count", InstanceQueries.SERVER_ASYNCHRONOUS_METRICS, Map.of())
			.ifPresent((values) -> {
				if (values.containsKey("Uptime")) {
					points.gauge("clickhouse_uptime_seconds", values.get("Uptime"));
				}
				double cores = values.getOrDefault("CGroupMaxCPU", 0.0) > 0 ? values.get("CGroupMaxCPU")
					: values.getOrDefault("NumberOfLogicalCPUCores", 0.0);
				if (cores > 0) {
					cpuCores = cores;
				}
			});
		Optional<Map<String, Double>> counters = readNamed("server counters and CPU time", InstanceQueries.SERVER_EVENTS,
			Map.of());
		if (counters.isPresent()) {
			publishGrowth(points, counters.get(), SERVER_COUNTER_EVENTS, serverBaselines, 1.0);
			publishGrowth(points, counters.get(), SERVER_CPU_EVENTS, cpuBaselines, cpuPercentPerMillisecond());
		}
		collectCpuTime(points);
	}

	/**
	 * Publishes the CPU time of Prism's reads and inserts in the window since the cursor. The query log is flushed
	 * every few seconds, so the window ends {@link #QUERY_LOG_LAG} before the sample and the cursor moves to that same
	 * time: a statement that finished just before the sample is counted by the next one, once it is in the log. The
	 * cursor only moves forward when the read worked and the batch was stored, so a failed read or write is covered by
	 * the next one.
	 */
	private void collectCpuTime(MetricPoints points) {
		Instant to = points.end().minus(QUERY_LOG_LAG).truncatedTo(ChronoUnit.SECONDS);
		Instant from = cpuCursor.staged();
		if (from == null) {
			cpuCursor.stage(to, points::onCommit);
			return;
		}
		if (!to.isAfter(from)) {
			return;
		}
		Map<String, Object> window = Map.of("from", from.getEpochSecond(), "to", to.getEpochSecond(),
			"comments", List.copyOf(CPU_MS_EVENTS.keySet()));
		readNamed("query CPU time", InstanceQueries.CPU_BY_LOG_COMMENT, window).ifPresent((values) -> {
			CPU_MS_EVENTS.forEach((comment, eventName) ->
				points.counter(eventName, values.getOrDefault(comment, 0.0) * cpuPercentPerMillisecond(), Map.of()));
			cpuCursor.stage(to, points::onCommit);
		});
	}

	private void readSlowFigures(MetricPoints points) {
		Optional<ClickHouseRow> lastDay = readOne("events in the last day", InstanceQueries.EVENTS_LAST_DAY, Map.of());
		lastDay.ifPresent((row) -> {
			double events = row.getDouble("events");
			points.gauge("events_last_day", events);
			points.gauge("events_avg_per_hour", events / HOURS_PER_DAY);
		});
		readOne("event shape", InstanceQueries.EVENTS_WEEK_SHAPE, Map.of()).ifPresent((row) -> {
			points.gauge("events_projects_week", row.getDouble("projects"));
			points.gauge("events_types_week", row.getDouble("event_types"));
		});
		lastDay.ifPresent((row) -> {
			long modulus = Math.max(1, (long) Math.ceil(row.getDouble("events") / PROPERTY_SAMPLE_SIZE));
			readOne("properties per event", InstanceQueries.EVENTS_PROPERTIES_PER_EVENT,
				Map.of("sampleModulus", modulus, "sampleLimit", PROPERTY_SAMPLE_LIMIT)).ifPresent((sample) -> {
					double average = sample.getDouble("properties_per_event");
					if (Double.isFinite(average)) {
						points.gauge("events_properties_per_event", average);
					}
				});
		});
	}

	private void named(MetricPoints points, String what, String sql,
		Map<String, String> eventNames) {
		readNamed(what, sql, Map.of()).ifPresent((values) -> eventNames.forEach((name, eventName) -> {
			if (values.containsKey(name)) {
				points.gauge(eventName, values.get(name));
			}
		}));
	}

	private Optional<Map<String, Double>> readNamed(String what, String sql, Map<String, Object> parameters) {
		Map<String, Double> values = new HashMap<>();
		try {
			for (ClickHouseRow row : queryRunner.run(sql, parameters, MONITOR_SETTINGS)) {
				values.put(row.getString("name"), row.getDouble("value"));
			}
		} catch (RuntimeException exception) {
			failed(what, exception);
			return Optional.empty();
		}
		return Optional.of(values);
	}

	private Optional<ClickHouseRow> readOne(String what, String sql, Map<String, Object> parameters) {
		try {
			return queryRunner.run(sql, parameters, MONITOR_SETTINGS).stream().findFirst();
		} catch (RuntimeException exception) {
			failed(what, exception);
			return Optional.empty();
		}
	}

	private void failed(String what, RuntimeException exception) {
		LOGGER.error("Could not read ClickHouse {}", what, exception);
		failedReads.add(what);
	}
}
