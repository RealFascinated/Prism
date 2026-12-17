package cc.fascinated.prism.analytics.clickhouse.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseConfiguration;
import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.support.SharedClickHouse;
import cc.fascinated.prism.support.TestProperties;
import com.clickhouse.client.api.Client;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.clickhouse.ClickHouseContainer;

class ClickHouseDatabaseBootstrapTests {

	private static ClickHouseContainer clickHouse;
	private static Client admin;

	@BeforeAll
	static void startContainer() {
		clickHouse = SharedClickHouse.plain();
		admin = new Client.Builder()
			.addEndpoint(clickHouse.getHttpUrl())
			.setUsername(clickHouse.getUsername())
			.setPassword(clickHouse.getPassword())
			.build();
	}

	@AfterAll
	static void stopContainer() {
		admin.close();
	}

	private static ClickHouseProperties properties(String database) {
		return TestProperties.clickHouse(clickHouse.getHttpUrl(), clickHouse.getUsername(), clickHouse.getPassword(),
			database, 4, 4, Duration.ofSeconds(1), "");
	}

	private static long databaseCount(String database) {
		return admin.queryAll("SELECT count() FROM system.databases WHERE name = '" + database + "'").get(0).getLong(1);
	}

	@Test
	void createsMissingDatabaseAndMigrates() {
		ClickHouseProperties properties = properties("prism_fresh");
		assertThat(databaseCount("prism_fresh")).isZero();

		ClickHouseDatabaseBootstrap.ensureExists(properties);
		try (Client client = ClickHouseConfiguration.build(properties, 2)) {
			new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN).migrate();
			assertThat(client.queryAll("SELECT count() FROM system.tables WHERE database = 'prism_fresh' "
				+ "AND name = 'events'").get(0).getLong(1)).isEqualTo(1);
		}
	}

	@Test
	void leavesExistingDatabaseUntouched() {
		admin.execute("CREATE DATABASE IF NOT EXISTS prism_existing").join();
		admin.execute("CREATE TABLE IF NOT EXISTS prism_existing.marker (id UInt8) ENGINE = Memory").join();

		ClickHouseDatabaseBootstrap.ensureExists(properties("prism_existing"));

		assertThat(admin.queryAll("SELECT count() FROM system.tables WHERE database = 'prism_existing' "
			+ "AND name = 'marker'").get(0).getLong(1)).isEqualTo(1);
	}

	@Test
	void rejectsUnsafeIdentifier() {
		assertThatThrownBy(() -> ClickHouseDatabaseBootstrap.ensureExists(properties("prism; DROP DATABASE default")))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("prism.clickhouse.database");
		assertThatThrownBy(() -> ClickHouseDatabaseBootstrap.ensureExists(properties("")))
			.isInstanceOf(IllegalStateException.class);
	}
}
