package cc.fascinated.prism.analytics.ingest.clickhouse;

import cc.fascinated.prism.analytics.clickhouse.ClickHouseInserter;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the accepted events of one client batch to {@code events} with a single async, deduplicated ClickHouse
 * INSERT (batched {@code JSONEachRow}).
 */
@Component
public class EventWriter {

	private static final DateTimeFormatter DATE_TIME_FORMAT =
		DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneOffset.UTC);

	private final ClickHouseInserter inserter;
	private final JsonMapper jsonMapper;

	public EventWriter(ClickHouseInserter inserter, JsonMapper jsonMapper) {
		this.inserter = inserter;
		this.jsonMapper = jsonMapper;
	}

	/**
	 * Hands the events to ClickHouse's async insert buffer and returns once it has accepted them, before they are
	 * flushed (see {@link ClickHouseInserter#insert}). Replaying the same {@code deduplicationToken} is dropped by
	 * ClickHouse, which makes retries idempotent.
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
		inserter.insert("events", serialize(projectId, retentionDays, receivedAt, events), deduplicationToken);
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
