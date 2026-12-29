package cc.fascinated.prism.analytics.ingest.clickhouse;

import cc.fascinated.prism.analytics.clickhouse.write.EncodedRows;
import cc.fascinated.prism.analytics.clickhouse.write.RowBinaryBuffer;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Encodes the accepted events of one client batch as {@code RowBinary} rows of {@code events}, ready to be stored with the
 * rows of other requests in one insert.
 */
public final class EventWriter {

	/** The columns of a row, in the order they are encoded. */
	public static final List<String> COLUMNS = List.of("ingest_group", "project_id", "event_name", "timestamp",
		"received_at", "value", "actor_id", "actor_kind", "retention_days", "properties", "top_level_property_count");

	private static final int ESTIMATED_ROW_BYTES = 320;

	/** The bytes ClickHouse's binary type encoding names the types of property values with. */
	private static final int TYPE_INT64 = 0x0A;
	private static final int TYPE_FLOAT64 = 0x0E;
	private static final int TYPE_STRING = 0x15;
	private static final int TYPE_BOOL = 0x2D;

	/**
	 * Encodes the rows straight into one buffer, without a per-row object, map or string, so the cost per event stays
	 * proportional to its size. Each property goes out with its type, which costs ClickHouse half of what parsing JSON
	 * text does and keeps a string exactly as sent: in JSON text ClickHouse turns one that looks like a date into a date.
	 *
	 * @param projectId     the tenant
	 * @param retentionDays the project's retention, written to every row
	 * @param receivedAt    server receive time, written to every row
	 * @param events        validated events, never empty
	 * @return the encoded rows, whose ingest group is stamped when they join one
	 */
	public static EncodedEvents encode(UUID projectId, int retentionDays, Instant receivedAt, List<ValidatedEvent> events) {
		RowBinaryBuffer rows = new RowBinaryBuffer(events.size() * ESTIMATED_ROW_BYTES);
		long receivedMillis = receivedAt.toEpochMilli();
		int[] groupOffsets = new int[events.size()];
		int row = 0;
		for (ValidatedEvent event : events) {
			groupOffsets[row++] = rows.length();
			rows.writeInt64(0);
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
			rows.writeInt32(event.properties().size());
		}
		return new EncodedEvents(new EncodedRows(rows.bytes(), rows.length(), events.size()), groupOffsets);
	}

	private static void writeProperties(RowBinaryBuffer rows, Map<String, Object> properties) {
		rows.writeArraySize(properties.size());
		for (Map.Entry<String, Object> property : properties.entrySet()) {
			rows.writeString(property.getKey());
			writeTyped(rows, property.getValue());
		}
	}

	private static void writeTyped(RowBinaryBuffer rows, Object value) {
		if (value instanceof String text) {
			rows.writeByte(TYPE_STRING);
			rows.writeString(text);
		} else if (value instanceof Boolean flag) {
			rows.writeByte(TYPE_BOOL);
			rows.writeByte(flag ? 1 : 0);
		} else if (value instanceof Double || value instanceof Float) {
			rows.writeByte(TYPE_FLOAT64);
			rows.writeFloat64(((Number) value).doubleValue());
		} else if (value instanceof Number number) {
			rows.writeByte(TYPE_INT64);
			rows.writeInt64(number.longValue());
		} else {
			throw new IllegalArgumentException("Unsupported property value type: " + value.getClass().getName());
		}
	}
}
