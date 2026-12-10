package cc.fascinated.prism.analytics.ingest.clickhouse;

import cc.fascinated.prism.analytics.clickhouse.ClickHouseFailures;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseMetrics;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.insert.InsertSettings;
import com.clickhouse.data.ClickHouseFormat;
import io.micrometer.core.instrument.Timer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the accepted events of one client batch to {@code events} with a single async, waited, deduplicated
 * ClickHouse INSERT (batched {@code JSONEachRow}).
 */
@Component
public class EventWriter {

	private static final Logger LOGGER = LoggerFactory.getLogger(EventWriter.class);
	private static final DateTimeFormatter DATE_TIME_FORMAT =
		DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneOffset.UTC);
	private static final long INSERT_TIMEOUT_SECONDS = 30;

	private final Client client;
	private final JsonMapper jsonMapper;
	private final ClickHouseMetrics metrics;

	public EventWriter(Client client, JsonMapper jsonMapper, ClickHouseMetrics metrics) {
		this.client = client;
		this.jsonMapper = jsonMapper;
		this.metrics = metrics;
	}

	/**
	 * Inserts the events and returns once ClickHouse has flushed the async insert. Replaying the same
	 * {@code deduplicationToken} is dropped by ClickHouse, which makes retries idempotent.
	 *
	 * @param projectId          the tenant
	 * @param retentionDays      the project's retention, written to every row
	 * @param receivedAt         server receive time, written to every row
	 * @param events             validated events, never empty
	 * @param deduplicationToken value of {@code insert_deduplication_token}
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the insert, 503
	 *                      {@code server_busy} when every ingest connection is in use
	 */
	public void write(UUID projectId, int retentionDays, Instant receivedAt, List<ValidatedEvent> events,
		String deduplicationToken) {
		byte[] body = serialize(projectId, retentionDays, receivedAt, events);
		InsertSettings settings = new InsertSettings()
			.serverSetting("async_insert", "1")
			.serverSetting("wait_for_async_insert", "1")
			// Without this, ClickHouse ignores insert_deduplication_token for async inserts.
			.serverSetting("async_insert_deduplicate", "1")
			.serverSetting("deduplicate_blocks_in_dependent_materialized_views", "1")
			.serverSetting("insert_deduplication_token", deduplicationToken);
		Timer.Sample sample = metrics.start();
		try {
			client.insert("events", new ByteArrayInputStream(body),
				ClickHouseFormat.JSONEachRow, settings).get(INSERT_TIMEOUT_SECONDS, TimeUnit.SECONDS).close();
			metrics.stop(sample, ClickHouseMetrics.INSERT, true);
		} catch (InterruptedException exception) {
			metrics.stop(sample, ClickHouseMetrics.INSERT, false);
			Thread.currentThread().interrupt();
			throw unavailable(exception);
		} catch (Exception exception) {
			metrics.stop(sample, ClickHouseMetrics.INSERT, false);
			if (ClickHouseFailures.isPoolExhausted(exception)) {
				LOGGER.warn("ClickHouse ingest pool exhausted");
				throw ApiException.serverBusy(exception);
			}
			LOGGER.error("ClickHouse insert failed", exception);
			throw unavailable(exception);
		}
	}

	private static ApiException unavailable(Exception cause) {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ingest_unavailable",
			"The events could not be saved. Try again with the same batch_id.", cause);
	}

	/**
	 * Serializes the rows straight to UTF-8 {@code JSONEachRow} bytes, without a per-row map or string, so the cost
	 * per event stays proportional to its size.
	 */
	private byte[] serialize(UUID projectId, int retentionDays, Instant receivedAt, List<ValidatedEvent> events) {
		String project = projectId.toString();
		String received = DATE_TIME_FORMAT.format(receivedAt);
		ByteArrayOutputStream body = new ByteArrayOutputStream(events.size() * 256);
		try (JsonGenerator generator = jsonMapper.createGenerator(body)) {
			for (ValidatedEvent event : events) {
				generator.writeStartObject();
				generator.writeStringProperty("project_id", project);
				generator.writeStringProperty("event_name", event.eventName());
				generator.writeStringProperty("timestamp", DATE_TIME_FORMAT.format(event.timestamp()));
				generator.writeStringProperty("received_at", received);
				if (event.value() == null) {
					generator.writeNullProperty("value");
				} else {
					generator.writeNumberProperty("value", event.value());
				}
				generator.writeStringProperty("actor_id", event.actorId());
				generator.writeNumberProperty("retention_days", retentionDays);
				generator.writeName("properties");
				generator.writeStartObject();
				for (Map.Entry<String, Object> property : event.properties().entrySet()) {
					generator.writeName(property.getKey());
					generator.writePOJO(property.getValue());
				}
				generator.writeEndObject();
				generator.writeEndObject();
				generator.writeRaw('\n');
			}
		}
		return body.toByteArray();
	}
}
