package cc.fascinated.prism.analytics.clickhouse.migration;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.ClickHouseTestDatabase;
import cc.fascinated.prism.support.EventFixtures;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Checks the schema and the materialized views the bundled migrations leave behind, on the migrated database the
 * whole test JVM shares. Applying the migrations themselves is covered by {@link ClickHouseMigratorTests}.
 */
class ClickHouseMigratedSchemaTests {

	private static final DateTimeFormatter HOUR_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

	private static ClickHouseTestDatabase database;
	private static Client client;

	@BeforeAll
	static void useSharedDatabase() {
		database = ClickHouseTestDatabase.shared();
		client = database.client();
	}

	@BeforeEach
	void clearData() {
		database.clear();
	}

	private static String at(LocalDateTime hour, int minute) {
		return HOUR_FORMAT.format(hour.plusMinutes(minute));
	}

	private long count(String sql) {
		return client.queryAll(sql).get(0).getLong(1);
	}

	@Test
	void createsEventsColumnsIndexesAndSettings() {

		assertThat(count("SELECT count() FROM system.columns WHERE database = currentDatabase() AND table = 'events' "
			+ "AND name LIKE 'prop%'")).isEqualTo(1);
		assertThat(count("SELECT count() FROM system.columns WHERE database = currentDatabase() AND table = 'events' "
			+ "AND name = 'properties' AND type LIKE 'JSON%'")).isEqualTo(1);
		assertThat(count("SELECT count() FROM system.data_skipping_indices WHERE database = currentDatabase() "
			+ "AND table = 'events' AND name = 'received_at_minmax'")).isEqualTo(1);

		String createStatement = client.queryAll("SHOW CREATE TABLE events").get(0).getString(1);
		assertThat(createStatement)
			.contains("PARTITION BY toYYYYMM(timestamp)")
			.contains("non_replicated_deduplication_window = 1000000")
			.contains("TTL timestamp + toIntervalDay(retention_days)");
	}

	@Test
	void rollsUpInsertedEventsIntoHourlyTable() {
		String projectId = "00000000-0000-0000-0000-000000000001";
		// Recent timestamps are required: rows older than retention_days are dropped by the TTL as they are written.
		LocalDateTime firstHour = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.HOURS).minusHours(3);
		LocalDateTime secondHour = firstHour.plusHours(1);
		client.execute("INSERT INTO events (project_id, event_name, timestamp, value, retention_days) VALUES "
			+ "('" + projectId + "', 'purchase', '" + at(firstHour, 5) + "', 10, 30), "
			+ "('" + projectId + "', 'purchase', '" + at(firstHour, 55) + "', 4, 30), "
			+ "('" + projectId + "', 'purchase', '" + at(secondHour, 0) + "', NULL, 30), "
			+ "('" + projectId + "', 'login', '" + at(firstHour, 10) + "', NULL, 30)").join();

		List<GenericRecord> rows = client.queryAll("SELECT event_name, toString(hour) AS hour, sum(event_count) AS event_count, "
			+ "sum(value_count) AS value_count, sum(value_sum) AS value_sum, min(value_min) AS value_min, "
			+ "max(value_max) AS value_max FROM events_hourly GROUP BY event_name, hour ORDER BY event_name, hour");

		assertThat(rows).hasSize(3);
		GenericRecord login = rows.get(0);
		assertThat(login.getString("event_name")).isEqualTo("login");
		assertThat(login.getLong("event_count")).isEqualTo(1);
		assertThat(login.getLong("value_count")).isZero();
		assertThat(login.getObject("value_min")).isNull();
		assertThat(login.getObject("value_max")).isNull();

		GenericRecord purchaseTenOClock = rows.get(1);
		assertThat(purchaseTenOClock.getString("hour")).isEqualTo(HOUR_FORMAT.format(firstHour));
		assertThat(purchaseTenOClock.getLong("event_count")).isEqualTo(2);
		assertThat(purchaseTenOClock.getLong("value_count")).isEqualTo(2);
		assertThat(purchaseTenOClock.getDouble("value_sum")).isEqualTo(14.0);
		assertThat(purchaseTenOClock.getDouble("value_min")).isEqualTo(4.0);
		assertThat(purchaseTenOClock.getDouble("value_max")).isEqualTo(10.0);

		GenericRecord purchaseElevenOClock = rows.get(2);
		assertThat(purchaseElevenOClock.getLong("event_count")).isEqualTo(1);
		assertThat(purchaseElevenOClock.getLong("value_count")).isZero();
		assertThat(purchaseElevenOClock.getDouble("value_sum")).isZero();
		assertThat(purchaseElevenOClock.getObject("value_min")).isNull();
		assertThat(purchaseElevenOClock.getObject("value_max")).isNull();
	}

	@Test
	void createsActorDayObjectsWithTheActorKindColumn() {

		assertThat(count("SELECT count() FROM system.tables WHERE database = currentDatabase() "
			+ "AND name IN ('actor_activity_names', 'actor_day', 'actor_day_mv', 'actor_day_backfill_progress')"))
			.isEqualTo(4);
		assertThat(count("SELECT count() FROM system.columns WHERE database = currentDatabase() AND table = 'events' "
			+ "AND name = 'actor_kind' AND position(default_expression, 'generic') > 0")).isEqualTo(1);
	}

	@Test
	void actorDayViewWritesOnlyActiveNames() {
		String projectId = "00000000-0000-0000-0000-000000000002";
		LocalDateTime hour = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.HOURS).minusHours(3);
		client.execute("INSERT INTO actor_activity_names (project_id, actor_kind, event_name, revision, active) VALUES "
			+ "('" + projectId + "', 'actor', 'purchase', 1, 1), ('" + projectId + "', 'actor', 'login', 1, 0), "
			+ "('" + projectId + "', 'generic', '', 1, 1)").join();

		EventFixtures.insertStoredEvents(client,
			"('" + projectId + "', 'actor', 'purchase', 'a1', '" + at(hour, 5) + "', 30)",
			"('" + projectId + "', 'actor', 'login', 'a1', '" + at(hour, 10) + "', 30)",
			"('" + projectId + "', 'actor', 'purchase', '', '" + at(hour, 15) + "', 30)",
			"('" + projectId + "', 'generic', 'anything', 'g1', '" + at(hour, 20) + "', 30)");

		assertThat(client.queryAll("SELECT actor_kind, event_name FROM actor_day WHERE project_id = '" + projectId
			+ "' ORDER BY actor_kind, event_name"))
			.extracting(record -> record.getString("actor_kind") + "/" + record.getString("event_name"))
			.containsExactly("actor/purchase", "generic/anything");
	}
}
