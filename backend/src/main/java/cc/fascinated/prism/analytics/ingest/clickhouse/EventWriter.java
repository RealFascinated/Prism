package cc.fascinated.prism.analytics.ingest.clickhouse;

import cc.fascinated.prism.analytics.clickhouse.write.ClickHouseInserter;
import cc.fascinated.prism.analytics.clickhouse.write.RowBinaryBuffer;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Writes the accepted events of one client batch to {@code events} with a single async, deduplicated ClickHouse
 * INSERT in {@code RowBinary}.
 */
@Component
public class EventWriter {

	private static final List<String> COLUMNS = List.of("project_id", "event_name", "timestamp", "received_at", "value",
		"actor_id", "actor_kind", "retention_days", "properties");
	private static final int ESTIMATED_ROW_BYTES = 192;

	private final ClickHouseInserter inserter;

	public EventWriter(ClickHouseInserter inserter) {
		this.inserter = inserter;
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
		inserter.insertRowBinary("events", COLUMNS, encode(projectId, retentionDays, receivedAt, events),
			deduplicationToken);
	}

	/**
	 * Encodes the rows straight into one buffer, without a per-row object, map or string, so the cost per event stays
	 * proportional to its size. Properties go out as JSON text, which ClickHouse reads into its {@code JSON} column.
	 */
	private static RowBinaryBuffer encode(UUID projectId, int retentionDays, Instant receivedAt,
		List<ValidatedEvent> events) {
		RowBinaryBuffer rows = new RowBinaryBuffer(events.size() * ESTIMATED_ROW_BYTES);
		long receivedMillis = receivedAt.toEpochMilli();
		for (ValidatedEvent event : events) {
			rows.writeUuid(projectId);
			rows.writeString(event.eventName());
			rows.writeInt64(event.timestamp().toEpochMilli());
			rows.writeInt64(receivedMillis);
			if (event.value() == null) {
				rows.writeByte(1);
			} else {
				rows.writeByte(0);
				rows.writeFloat64(event.value());
			}
			rows.writeString(event.actorId());
			rows.writeString(event.actorKind());
			rows.writeUInt16(retentionDays);
			writeProperties(rows, event.properties());
		}
		return rows;
	}

	private static void writeProperties(RowBinaryBuffer rows, Map<String, Object> properties) {
		int start = rows.beginLengthPrefixed();
		rows.writeByte('{');
		boolean first = true;
		for (Map.Entry<String, Object> property : properties.entrySet()) {
			if (!first) {
				rows.writeByte(',');
			}
			first = false;
			writeJsonString(rows, property.getKey());
			rows.writeByte(':');
			writeJsonValue(rows, property.getValue());
		}
		rows.writeByte('}');
		rows.endLengthPrefixed(start);
	}

	private static void writeJsonValue(RowBinaryBuffer rows, Object value) {
		if (value instanceof String text) {
			writeJsonString(rows, text);
		} else if (value instanceof Boolean flag) {
			rows.writeAscii(flag ? "true" : "false");
		} else if (value instanceof Double || value instanceof Float) {
			rows.writeAscii(Double.toString(((Number) value).doubleValue()));
		} else if (value instanceof Number number) {
			rows.writeDecimal(number.longValue());
		} else {
			throw new IllegalArgumentException("Unsupported property value type: " + value.getClass().getName());
		}
	}

	/**
	 * Writes a JSON string. An unpaired surrogate is written as a JSON unicode escape, as a JSON generator does, because
	 * JSON text can carry it where UTF-8 cannot.
	 */
	private static void writeJsonString(RowBinaryBuffer rows, String text) {
		rows.writeByte('"');
		int size = text.length();
		int plainStart = 0;
		for (int index = 0; index < size; index++) {
			char character = text.charAt(index);
			boolean pairedSurrogate = Character.isHighSurrogate(character) && index + 1 < size
				&& Character.isLowSurrogate(text.charAt(index + 1));
			if (character >= 0x20 && character != '"' && character != '\\' && !Character.isSurrogate(character)) {
				continue;
			}
			if (pairedSurrogate) {
				index++;
				continue;
			}
			rows.writeUtf8(text, plainStart, index);
			writeEscape(rows, character);
			plainStart = index + 1;
		}
		rows.writeUtf8(text, plainStart, size);
		rows.writeByte('"');
	}

	private static void writeEscape(RowBinaryBuffer rows, char character) {
		switch (character) {
			case '"' -> rows.writeAscii("\\\"");
			case '\\' -> rows.writeAscii("\\\\");
			default -> {
				rows.writeAscii("\\u");
				String hex = Integer.toHexString(character);
				rows.writeAscii("0000".substring(hex.length()) + hex);
			}
		}
	}
}
