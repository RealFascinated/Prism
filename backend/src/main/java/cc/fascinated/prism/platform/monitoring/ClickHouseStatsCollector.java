package cc.fascinated.prism.platform.monitoring;

import cc.fascinated.prism.analytics.clickhouse.ClickHouseProperties;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Reads the health of ClickHouse and the size of the events table as gauge events: event counts, disk use and the
 * server's own counters.
 * <p>
 * The cheap figures are read on every call. The aggregates that look into the events table (24 hour count, properties
 * per event, projects, event types) are read at most once per {@code prism.metrics.slow-interval} and their last
 * values are published again in between, so a panel always finds a recent sample and ClickHouse is not asked often.
 * Each group of figures fails alone: a failing statement is logged and its figures are left out.
 * <p>
 * The tiered storage figures (per disk space and data, cache, moves and S3 traffic) are only read when
 * {@code prism.clickhouse.storage-policy} is set. S3 and cache counters are published as the growth since the previous
 * sample, so a panel can sum them over any interval; the first sample after a start and a ClickHouse restart publish
 * nothing for them. The CPU time of Prism's own queries and inserts is read from the query log the same way, as the
 * growth since the previous sample; the first sample after a start publishes nothing for it.
 */
@Component
public class ClickHouseStatsCollector {

	private static final Logger LOGGER = LoggerFactory.getLogger(ClickHouseStatsCollector.class);

	static final String EVENTS_TABLE = "events";
	static final int PROPERTY_SAMPLE_SIZE = 10_000;
	private static final int HOURS_PER_DAY = 24;

	private static final Map<String, String> SERVER_METRIC_EVENTS = Map.of(
		"Query", "clickhouse_queries_running",
		"MemoryTracking", "clickhouse_memory_tracked_bytes",
		"PendingAsyncInsert", "clickhouse_async_insert_queue",
		"Merge", "clickhouse_merges_running");
	private static final Map<String, String> SERVER_COUNTER_EVENTS = Map.of(
		"FailedInsertQuery", "clickhouse_failed_inserts",
		"FailedSelectQuery", "clickhouse_failed_selects");
	private static final Map<String, String> CPU_MS_EVENTS = Map.of(
		ClickHouseQuerySettings.QUERY_LOG_COMMENT, "clickhouse_query_cpu_ms",
		ClickHouseQuerySettings.INGEST_LOG_COMMENT, "clickhouse_ingest_cpu_ms");

	private static final Map<String, String> TIERED_METRIC_EVENTS = Map.of(
		"FilesystemCacheSize", "clickhouse_cache_bytes",
		"FilesystemCacheElements", "clickhouse_cache_elements",
		"BackgroundMovePoolTask", "clickhouse_move_pool_tasks");
	private static final Map<String, String> TIERED_COUNTER_EVENTS = Map.of(
		"CachedReadBufferReadFromCacheBytes", "clickhouse_cache_read_bytes",
		"CachedReadBufferReadFromSourceBytes", "clickhouse_source_read_bytes",
		"S3ReadRequestsCount", "clickhouse_s3_read_requests",
		"S3WriteRequestsCount", "clickhouse_s3_write_requests",
		"S3ReadRequestsErrors", "clickhouse_s3_read_errors",
		"S3WriteRequestsErrors", "clickhouse_s3_write_errors");

	private final QueryRunner queryRunner;
	private final boolean tieredStorage;
	private final Map<String, Double> previousCounters = new HashMap<>();
	private final Duration slowInterval;
	private List<ValidatedEvent> slowFigures = List.of();
	private Instant slowFiguresReadAt = Instant.EPOCH;
	private Instant previousCpuSampleAt;

	public ClickHouseStatsCollector(QueryRunner queryRunner, MonitoringProperties properties,
		ClickHouseProperties clickHouseProperties) {
		this.queryRunner = queryRunner;
		this.tieredStorage = !clickHouseProperties.storagePolicy().isEmpty();
		this.slowInterval = properties.slowInterval();
	}

	/**
	 * Reads every figure, running the costly ones only when the slow interval has passed.
	 *
	 * @param now the time written on every event
	 * @return the gauge events; figures that could not be read are missing, and are read again on the next call
	 */
	public synchronized List<ValidatedEvent> collect(Instant now) {
		List<ValidatedEvent> events = new ArrayList<>();
		collectEvents(events, now);
		collectStorage(events, now);
		collectServer(events, now);
		if (tieredStorage) {
			collectTieredStorage(events, now);
		}
		if (slowFigures.isEmpty() || !now.isBefore(slowFiguresReadAt.plus(slowInterval))) {
			slowFigures = readSlowFigures(now);
			slowFiguresReadAt = now;
		} else {
			slowFigures = slowFigures.stream().map((event) -> withTimestamp(event, now)).toList();
		}
		events.addAll(slowFigures);
		return events;
	}

	private void collectEvents(List<ValidatedEvent> events, Instant now) {
		readOne("events", InstanceQueries.EVENTS_STORED, Map.of()).ifPresent((row) -> {
			long stored = row.getLong("stored");
			GaugeEvents.add(events, "events_stored", now, stored);
			if (stored > 0) {
				GaugeEvents.add(events, "events_latest_age_seconds", now, Math.max(0, row.getLong("latest_age_ms")) / 1000.0);
			}
		});
		readOne("events in the last hour", InstanceQueries.EVENTS_LAST_HOUR, Map.of())
			.ifPresent((row) -> GaugeEvents.add(events, "events_last_hour", now, row.getDouble("events")));
	}

	private void collectStorage(List<ValidatedEvent> events, Instant now) {
		readOne("storage", InstanceQueries.TABLE_STORAGE, Map.of("table", EVENTS_TABLE)).ifPresent((row) -> {
			double disk = row.getDouble("disk_bytes");
			double uncompressed = row.getDouble("uncompressed_bytes");
			double storedRows = row.getDouble("stored_rows");
			GaugeEvents.add(events, "storage_disk_bytes", now, disk);
			GaugeEvents.add(events, "storage_uncompressed_bytes", now, uncompressed);
			GaugeEvents.add(events, "storage_parts", now, row.getDouble("parts"));
			if (disk > 0) {
				GaugeEvents.add(events, "storage_compression_ratio", now, uncompressed / disk);
			}
			if (storedRows > 0) {
				GaugeEvents.add(events, "storage_bytes_per_event", now, disk / storedRows);
			}
		});
		readOne("disk space", InstanceQueries.DISK_SPACE, Map.of()).ifPresent((row) -> {
			GaugeEvents.add(events, "storage_disk_free_bytes", now, row.getDouble("free_space"));
			GaugeEvents.add(events, "storage_disk_total_bytes", now, row.getDouble("total_space"));
		});
	}

	private void collectTieredStorage(List<ValidatedEvent> events, Instant now) {
		try {
			for (GenericRecord row : queryRunner.run(InstanceQueries.DISKS_SPACE, Map.of(), Map.of())) {
				Map<String, Object> disk = Map.of("disk", row.getString("disk"));
				double free = row.getDouble("free_space");
				double total = row.getDouble("total_space");
				GaugeEvents.add(events, "clickhouse_disk_free_bytes", now, free, disk);
				GaugeEvents.add(events, "clickhouse_disk_total_bytes", now, total, disk);
				if (total > 0) {
					GaugeEvents.add(events, "clickhouse_disk_free_ratio", now, free / total, disk);
				}
			}
		} catch (RuntimeException exception) {
			LOGGER.warn("Could not read ClickHouse disk space", exception);
		}
		try {
			for (GenericRecord row : queryRunner.run(InstanceQueries.TABLE_STORAGE_BY_DISK,
				Map.of("table", EVENTS_TABLE), Map.of())) {
				Map<String, Object> disk = Map.of("disk", row.getString("disk"));
				GaugeEvents.add(events, "clickhouse_tier_data_bytes", now, row.getDouble("bytes"), disk);
				GaugeEvents.add(events, "clickhouse_tier_parts", now, row.getDouble("parts"), disk);
			}
		} catch (RuntimeException exception) {
			LOGGER.warn("Could not read ClickHouse data per disk", exception);
		}
		readOne("moves", InstanceQueries.MOVES_RUNNING, Map.of())
			.ifPresent((row) -> GaugeEvents.add(events, "clickhouse_moves_running", now, row.getDouble("moves")));
		named(events, now, "tiered storage metrics", InstanceQueries.TIERED_STORAGE_METRICS, TIERED_METRIC_EVENTS);
		collectCounterGrowth(events, now);
	}

	private void collectCounterGrowth(List<ValidatedEvent> events, Instant now) {
		Optional<Map<String, Double>> counters = readNamed("tiered storage counters",
			InstanceQueries.TIERED_STORAGE_EVENTS, Map.of());
		if (counters.isEmpty()) {
			return;
		}
		TIERED_COUNTER_EVENTS.forEach((name, eventName) -> {
			double current = counters.get().getOrDefault(name, 0.0);
			Double previous = previousCounters.put(name, current);
			if (previous != null) {
				GaugeEvents.add(events, eventName, now, current - previous);
			}
		});
	}

	private void collectServer(List<ValidatedEvent> events, Instant now) {
		named(events, now, "server metrics", InstanceQueries.SERVER_METRICS, SERVER_METRIC_EVENTS);
		named(events, now, "server counters", InstanceQueries.SERVER_EVENTS, SERVER_COUNTER_EVENTS);
		readNamed("server uptime and CPU", InstanceQueries.SERVER_ASYNCHRONOUS_METRICS, Map.of()).ifPresent((values) -> {
			if (values.containsKey("Uptime")) {
				GaugeEvents.add(events, "clickhouse_uptime_seconds", now, values.get("Uptime"));
			}
			if (values.containsKey("OSUserTimeNormalized") && values.containsKey("OSSystemTimeNormalized")) {
				GaugeEvents.add(events, "clickhouse_cpu_ratio", now,
					values.get("OSUserTimeNormalized") + values.get("OSSystemTimeNormalized"));
			}
		});
		collectCpuTime(events, now);
	}

	/**
	 * Publishes the CPU time of Prism's reads and inserts in the window since the previous sample. The window only
	 * moves forward when the read worked, so a failed read is covered by the next one.
	 */
	private void collectCpuTime(List<ValidatedEvent> events, Instant now) {
		if (previousCpuSampleAt == null) {
			previousCpuSampleAt = now;
			return;
		}
		Map<String, Object> window = Map.of("from", previousCpuSampleAt.getEpochSecond(), "to", now.getEpochSecond(),
			"comments", List.copyOf(CPU_MS_EVENTS.keySet()));
		readNamed("query CPU time", InstanceQueries.CPU_BY_LOG_COMMENT, window).ifPresent((values) -> {
			CPU_MS_EVENTS.forEach((comment, eventName) ->
				GaugeEvents.add(events, eventName, now, values.getOrDefault(comment, 0.0)));
			previousCpuSampleAt = now;
		});
	}

	private List<ValidatedEvent> readSlowFigures(Instant now) {
		List<ValidatedEvent> events = new ArrayList<>();
		readOne("events in the last day", InstanceQueries.EVENTS_LAST_DAY, Map.of()).ifPresent((row) -> {
			double lastDay = row.getDouble("events");
			GaugeEvents.add(events, "events_last_day", now, lastDay);
			GaugeEvents.add(events, "events_avg_per_hour", now, lastDay / HOURS_PER_DAY);
		});
		readOne("event shape", InstanceQueries.EVENTS_WEEK_SHAPE, Map.of()).ifPresent((row) -> {
			GaugeEvents.add(events, "events_projects_week", now, row.getDouble("projects"));
			GaugeEvents.add(events, "events_types_week", now, row.getDouble("event_types"));
		});
		readOne("properties per event", InstanceQueries.EVENTS_PROPERTIES_PER_EVENT,
			Map.of("sampleSize", PROPERTY_SAMPLE_SIZE))
			.ifPresent((row) -> GaugeEvents.add(events, "events_properties_per_event", now,
				row.getDouble("properties_per_event")));
		return List.copyOf(events);
	}

	private void named(List<ValidatedEvent> events, Instant now, String what, String sql,
		Map<String, String> eventNames) {
		readNamed(what, sql, Map.of()).ifPresent((values) -> eventNames.forEach((name, eventName) -> {
			if (values.containsKey(name)) {
				GaugeEvents.add(events, eventName, now, values.get(name));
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

	private static ValidatedEvent withTimestamp(ValidatedEvent event, Instant now) {
		return new ValidatedEvent(event.eventName(), now, event.value(), event.actorId(), event.properties());
	}
}
