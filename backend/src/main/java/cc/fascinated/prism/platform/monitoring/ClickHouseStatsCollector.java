package cc.fascinated.prism.platform.monitoring;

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
	private static final Map<String, String> ASYNCHRONOUS_METRIC_EVENTS = Map.of(
		"Uptime", "clickhouse_uptime_seconds");

	private final QueryRunner queryRunner;
	private final Duration slowInterval;
	private List<ValidatedEvent> slowFigures = List.of();
	private Instant slowFiguresReadAt = Instant.EPOCH;

	public ClickHouseStatsCollector(QueryRunner queryRunner, MonitoringProperties properties) {
		this.queryRunner = queryRunner;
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

	private void collectServer(List<ValidatedEvent> events, Instant now) {
		named(events, now, "server metrics", InstanceQueries.SERVER_METRICS, SERVER_METRIC_EVENTS);
		named(events, now, "server counters", InstanceQueries.SERVER_EVENTS, SERVER_COUNTER_EVENTS);
		named(events, now, "server uptime", InstanceQueries.SERVER_ASYNCHRONOUS_METRICS, ASYNCHRONOUS_METRIC_EVENTS);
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
		Map<String, Double> values = new HashMap<>();
		try {
			for (GenericRecord row : queryRunner.run(sql, Map.of(), Map.of())) {
				values.put(row.getString("name"), row.getDouble("value"));
			}
		} catch (RuntimeException exception) {
			LOGGER.warn("Could not read ClickHouse {}", what);
			return;
		}
		eventNames.forEach((name, eventName) -> {
			if (values.containsKey(name)) {
				GaugeEvents.add(events, eventName, now, values.get(name));
			}
		});
	}

	private Optional<GenericRecord> readOne(String what, String sql, Map<String, Object> parameters) {
		try {
			return queryRunner.run(sql, parameters, Map.of()).stream().findFirst();
		} catch (RuntimeException exception) {
			LOGGER.warn("Could not read ClickHouse {}", what);
			return Optional.empty();
		}
	}

	private static ValidatedEvent withTimestamp(ValidatedEvent event, Instant now) {
		return new ValidatedEvent(event.eventName(), now, event.value(), event.actorId(), event.properties());
	}
}
