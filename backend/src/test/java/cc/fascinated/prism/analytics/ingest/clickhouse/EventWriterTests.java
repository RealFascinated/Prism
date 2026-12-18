package cc.fascinated.prism.analytics.ingest.clickhouse;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.ingest.commit.BatchKey;
import cc.fascinated.prism.analytics.ingest.commit.CommitTable;
import cc.fascinated.prism.analytics.ingest.commit.IngestBatch;
import cc.fascinated.prism.analytics.ingest.commit.IngestCommitter;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Reads back what the RowBinary writer stored, because a wrong byte layout is only visible in the real column types.
 */
class EventWriterTests extends IntegrationTestBase {

	@Autowired
	private IngestCommitter committer;
	@Autowired
	private Client clickHouse;

	@Test
	void storesEveryColumnAndPropertyTypeAsSent() {
		UUID projectId = UUID.randomUUID();
		Instant timestamp = Instant.parse("2026-12-18T09:59:58.123Z");
		Instant receivedAt = Instant.parse("2026-12-18T10:00:00.456789Z");
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("text", "quote \" backslash \\ newline \n tab \t nul \u0000 caf\u00e9 \u4e16\u754c \ud83d\ude00");
		properties.put("big", Long.MAX_VALUE);
		properties.put("small", Long.MIN_VALUE);
		properties.put("zero", 0L);
		properties.put("ratio", 0.1);
		properties.put("exponent", 1.0E10);
		properties.put("tiny", Double.MIN_VALUE);
		properties.put("flag", true);
		List<ValidatedEvent> events = List.of(
			new ValidatedEvent("p\u00e9age.view", timestamp, 2.5, "player", "actor-\u00e9", properties),
			new ValidatedEvent("plain", timestamp.plusMillis(1), null, "generic", "", new LinkedHashMap<>()));

		committer.commit(IngestBatch.of(BatchKey.of(projectId, UUID.randomUUID()))
			.with(CommitTable.EVENTS, EventWriter.encode(projectId, 65535, receivedAt, events)));

		List<GenericRecord> rows = clickHouse.queryAll("SELECT event_name, toUnixTimestamp64Milli(timestamp) AS ts, "
			+ "toUnixTimestamp64Milli(received_at) AS received, value, actor_id, actor_kind, retention_days, "
			+ "toString(properties.text) AS text, dynamicType(properties.big) AS bigType, properties.big AS big, "
			+ "properties.small AS small, properties.zero AS zero, properties.ratio AS ratio, "
			+ "dynamicType(properties.exponent) AS exponentType, properties.exponent AS exponent, "
			+ "properties.tiny AS tiny, properties.flag AS flag, toString(properties) AS json "
			+ "FROM events WHERE project_id = '" + projectId + "' ORDER BY timestamp");
		assertThat(rows).hasSize(2);
		GenericRecord first = rows.get(0);
		assertThat(first.getString("event_name")).isEqualTo("p\u00e9age.view");
		assertThat(first.getLong("ts")).isEqualTo(timestamp.toEpochMilli());
		assertThat(first.getLong("received")).isEqualTo(receivedAt.toEpochMilli());
		assertThat(first.getDouble("value")).isEqualTo(2.5);
		assertThat(first.getString("actor_id")).isEqualTo("actor-\u00e9");
		assertThat(first.getString("actor_kind")).isEqualTo("player");
		assertThat(first.getInteger("retention_days")).isEqualTo(65535);
		assertThat(first.getString("text")).startsWith("quote \" backslash \\ newline \n tab \t nul \u0000 caf\u00e9");
		assertThat(first.getString("text")).endsWith("\u4e16\u754c \ud83d\ude00");
		assertThat(first.getString("bigType")).isEqualTo("Int64");
		assertThat(first.getLong("big")).isEqualTo(Long.MAX_VALUE);
		assertThat(first.getLong("small")).isEqualTo(Long.MIN_VALUE);
		assertThat(first.getLong("zero")).isZero();
		assertThat(first.getDouble("ratio")).isEqualTo(0.1);
		assertThat(first.getString("exponentType")).isEqualTo("Float64");
		assertThat(first.getDouble("exponent")).isEqualTo(1.0E10);
		assertThat(first.getDouble("tiny")).isEqualTo(Double.MIN_VALUE);
		assertThat(first.getBoolean("flag")).isTrue();
		GenericRecord second = rows.get(1);
		assertThat(second.hasValue("value")).isFalse();
		assertThat(second.getString("actor_kind")).isEqualTo("generic");
		assertThat(second.getString("json")).isEqualTo("{}");
	}
}
