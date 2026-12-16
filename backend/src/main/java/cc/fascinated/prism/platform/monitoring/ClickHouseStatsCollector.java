package cc.fascinated.prism.platform.monitoring;

import cc.fascinated.prism.analytics.clickhouse.ClickHouseProperties;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Duration;
import java.time.Instant;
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
 * Each group of figures fails alone: a failing statement is logged and its figures are left out.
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
	private static final int HOURS_PER_DAY = 24;

	static final Map<String, String> SERVER_METRIC_EVENTS = Map.of(
		"Query", "clickhouse_queries_running",
		"MemoryTracking", "clickhouse_memory_tracked_bytes",
		"PendingAsyncInsert", "clickhouse_async_insert_queue",
		"Merge", "clickhouse_merges_running");
	static final Map<String, String> SERVER_COUNTER_EVENTS = Map.of(
		"FailedInsertQuery", "clickhouse_failed_inserts",
		"FailedSelectQuery", "clickhouse_failed_selects");
	static final Map<String, String> SERVER_CPU_EVENTS = Map.of("CpuTimeMs", "clickhouse_cpu_ms");
	static final Map<String, String> CPU_MS_EVENTS = Map.of(
		ClickHouseQuerySettings.QUERY_LOG_COMMENT, "clickhouse_query_cpu_ms",
		ClickHouseQuerySettings.INGEST_LOG_COMMENT, "clickhouse_ingest_cpu_ms");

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
	private final StagedValue<Map<String, Double>> cpuBaselines = new StagedValue<>(Map.of());
	private final StagedValue<Instant> cpuCursor = new StagedValue<>(null);
	private final Duration slowInterval;
	private List<ValidatedMetric> slowFigures = List.of();
	private Instant slowFiguresReadAt = Instant.EPOCH;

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
		collectStorage(points);
		collectServer(points);
		if (tieredStorage) {
			collectTieredStorage(points);
		}
		Instant now = points.end();
		if (slowFigures.isEmpty() || !now.isBefore(slowFiguresReadAt.plus(slowInterval))) {
			MetricPoints fresh = new MetricPoints(points.start(), points.end());
			readSlowFigures(fresh);
			slowFigures = fresh.points();
			slowFiguresReadAt = now;
		}
		points.repeat(slowFigures);
	}

	@Override
	public synchronized void rollback() {
		tieredBaselines.rollback();
		serverBaselines.rollback();
		cpuBaselines.rollback();
		cpuCursor.rollback();
	}

	private void collectEvents(MetricPoints points) {
		readOne("events", InstanceQueries.EVENTS_STORED, Map.of()).ifPresent((row) -> {
			long stored = row.getLong("stored");
			points.gauge("events_stored", stored);
			if (stored > 0) {
				points.gauge("events_latest_age_seconds", Math.max(0, row.getLong("latest_age_ms")) / 1000.0);
			}
		});
		readOne("events in the last hour", InstanceQueries.EVENTS_LAST_HOUR, Map.of())
			.ifPresent((row) -> points.gauge("events_last_hour", row.getDouble("events")));
	}

	private void collectStorage(MetricPoints points) {
		readOne("storage", InstanceQueries.TABLE_STORAGE, Map.of("table", EVENTS_TABLE)).ifPresent((row) -> {
			double disk = row.getDouble("disk_bytes");
			double uncompressed = row.getDouble("uncompressed_bytes");
			double storedRows = row.getDouble("stored_rows");
			points.gauge("storage_disk_bytes", disk);
			points.gauge("storage_uncompressed_bytes", uncompressed);
			points.gauge("storage_parts", row.getDouble("parts"));
			if (disk > 0) {
				points.gauge("storage_compression_ratio", uncompressed / disk);
			}
			if (storedRows > 0) {
				points.gauge("storage_bytes_per_event", disk / storedRows);
			}
		});
		readOne("disk space", InstanceQueries.DISK_SPACE, Map.of()).ifPresent((row) -> {
			points.gauge("storage_disk_free_bytes", row.getDouble("free_space"));
			points.gauge("storage_disk_total_bytes", row.getDouble("total_space"));
		});
	}

	private void collectTieredStorage(MetricPoints points) {
		try {
			for (GenericRecord row : queryRunner.run(InstanceQueries.DISKS_SPACE, Map.of(), Map.of())) {
				Map<String, String> disk = Map.of("disk", row.getString("disk"));
				double free = row.getDouble("free_space");
				double total = row.getDouble("total_space");
				points.gauge("clickhouse_disk_free_bytes", free, disk);
				points.gauge("clickhouse_disk_total_bytes", total, disk);
				if (total > 0) {
					points.gauge("clickhouse_disk_free_ratio", free / total, disk);
				}
			}
		} catch (RuntimeException exception) {
			LOGGER.warn("Could not read ClickHouse disk space", exception);
		}
		try {
			for (GenericRecord row : queryRunner.run(InstanceQueries.TABLE_STORAGE_BY_DISK,
				Map.of("table", EVENTS_TABLE), Map.of())) {
				Map<String, String> disk = Map.of("disk", row.getString("disk"));
				points.gauge("clickhouse_tier_data_bytes", row.getDouble("bytes"), disk);
				points.gauge("clickhouse_tier_parts", row.getDouble("parts"), disk);
			}
		} catch (RuntimeException exception) {
			LOGGER.warn("Could not read ClickHouse data per disk", exception);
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
		Map<String, Double> previous = baselines.staged();
		Map<String, Double> current = new HashMap<>();
		eventNames.forEach((name, metricName) -> {
			double total = counters.get().getOrDefault(name, 0.0);
			current.put(name, total);
			if (previous.containsKey(name) && total >= previous.get(name)) {
				points.counter(metricName, total - previous.get(name), Map.of());
			}
		});
		baselines.stage(current, points::onCommit);
	}

	private void collectServer(MetricPoints points) {
		named(points, "server metrics", InstanceQueries.SERVER_METRICS, SERVER_METRIC_EVENTS);
		publishGrowth(points, "server counters", InstanceQueries.SERVER_EVENTS, SERVER_COUNTER_EVENTS,
			serverBaselines);
		publishGrowth(points, "server CPU time", InstanceQueries.SERVER_CPU_EVENTS, SERVER_CPU_EVENTS, cpuBaselines);
		readNamed("server uptime", InstanceQueries.SERVER_ASYNCHRONOUS_METRICS, Map.of()).ifPresent((values) -> {
			if (values.containsKey("Uptime")) {
				points.gauge("clickhouse_uptime_seconds", values.get("Uptime"));
			}
		});
		collectCpuTime(points);
	}

	/**
	 * Publishes the CPU time of Prism's reads and inserts in the window since the cursor. The cursor only moves
	 * forward when the read worked and the batch was stored, so a failed read or write is covered by the next one.
	 */
	private void collectCpuTime(MetricPoints points) {
		Instant from = cpuCursor.staged();
		if (from == null) {
			cpuCursor.stage(points.end(), points::onCommit);
			return;
		}
		Map<String, Object> window = Map.of("from", from.getEpochSecond(), "to", points.end().getEpochSecond(),
			"comments", List.copyOf(CPU_MS_EVENTS.keySet()));
		readNamed("query CPU time", InstanceQueries.CPU_BY_LOG_COMMENT, window).ifPresent((values) -> {
			CPU_MS_EVENTS.forEach((comment, eventName) ->
				points.counter(eventName, values.getOrDefault(comment, 0.0), Map.of()));
			cpuCursor.stage(points.end(), points::onCommit);
		});
	}

	private void readSlowFigures(MetricPoints points) {
		readOne("events in the last day", InstanceQueries.EVENTS_LAST_DAY, Map.of()).ifPresent((row) -> {
			double lastDay = row.getDouble("events");
			points.gauge("events_last_day", lastDay);
			points.gauge("events_avg_per_hour", lastDay / HOURS_PER_DAY);
		});
		readOne("event shape", InstanceQueries.EVENTS_WEEK_SHAPE, Map.of()).ifPresent((row) -> {
			points.gauge("events_projects_week", row.getDouble("projects"));
			points.gauge("events_types_week", row.getDouble("event_types"));
		});
		readOne("properties per event", InstanceQueries.EVENTS_PROPERTIES_PER_EVENT,
			Map.of("sampleSize", PROPERTY_SAMPLE_SIZE))
			.ifPresent((row) -> points.gauge("events_properties_per_event", row.getDouble("properties_per_event")));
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
			for (GenericRecord row : queryRunner.run(sql, parameters, Map.of())) {
				values.put(row.getString("name"), row.getDouble("value"));
			}
		} catch (RuntimeException exception) {
			LOGGER.warn("Could not read ClickHouse {}", what, exception);
			return Optional.empty();
		}
		return Optional.of(values);
	}

	private Optional<GenericRecord> readOne(String what, String sql, Map<String, Object> parameters) {
		try {
			return queryRunner.run(sql, parameters, Map.of()).stream().findFirst();
		} catch (RuntimeException exception) {
			LOGGER.warn("Could not read ClickHouse {}", what, exception);
			return Optional.empty();
		}
	}
}
