package cc.fascinated.prism.analytics.clickhouse.migration;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.ClickHouseTestDatabase;
import cc.fascinated.prism.support.EventFixtures;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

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
			+ "max(value_max) AS value_max, toString(min(first_at)) AS first_at, toString(max(last_at)) AS last_at FROM events_hourly GROUP BY event_name, hour ORDER BY event_name, hour");

		assertThat(rows).hasSize(3);
		GenericRecord purchaseTenOClock = rows.get(1);
		assertThat(purchaseTenOClock.getString("hour")).isEqualTo(HOUR_FORMAT.format(firstHour));
		assertThat(purchaseTenOClock.getLong("event_count")).isEqualTo(2);
		assertThat(purchaseTenOClock.getLong("value_count")).isEqualTo(2);
		assertThat(purchaseTenOClock.getDouble("value_sum")).isEqualTo(14.0);
		assertThat(purchaseTenOClock.getDouble("value_min")).isEqualTo(4.0);
		assertThat(purchaseTenOClock.getDouble("value_max")).isEqualTo(10.0);
		assertThat(purchaseTenOClock.getString("first_at")).startsWith(at(firstHour, 5));
		assertThat(purchaseTenOClock.getString("last_at")).startsWith(at(firstHour, 55));
	}

	@Test
	void retiredActorTraitRowsAreDeletedFromEveryRollupAndNothingElseIsTouched() {
		String projectId = "00000000-0000-0000-0000-000000000003";
		LocalDateTime hour = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.HOURS).minusHours(3);
		EventFixtures.insertStoredEvents(client,
			"('" + projectId + "', 'generic', 'prism.actor_traits', 'g1', '" + at(hour, 5) + "', 30)",
			"('" + projectId + "', 'generic', 'purchase', 'g1', '" + at(hour, 10) + "', 30)");

		assertThat(countRows("events", projectId, "prism.actor_traits")).isPositive();
		assertThat(countRows("events_hourly", projectId, "prism.actor_traits")).isPositive();

		for (String migration : List.of("V72__delete_actor_trait_events.sql", "V73__delete_actor_trait_rollup.sql")) {
			client.execute(migrationSql(migration)).join();
		}

		for (String table : List.of("events", "events_hourly")) {
			assertThat(countRows(table, projectId, "prism.actor_traits")).as(table).isZero();
			assertThat(countRows(table, projectId, "purchase")).as(table).isPositive();
		}
	}

	private static String migrationSql(String fileName) {
		try {
			return new ClassPathResource("db/migration/clickhouse/" + fileName).getContentAsString(StandardCharsets.UTF_8);
		} catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
	}

	private long countRows(String table, String projectId, String eventName) {
		return client.queryAll("SELECT count() AS row_count FROM " + table + " WHERE project_id = '" + projectId
			+ "' AND event_name = '" + eventName + "'").get(0).getLong("row_count");
	}
}
