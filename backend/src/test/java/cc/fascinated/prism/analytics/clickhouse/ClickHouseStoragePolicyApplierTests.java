package cc.fascinated.prism.analytics.clickhouse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.support.TestImages;
import com.clickhouse.client.api.Client;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.clickhouse.ClickHouseContainer;
import org.testcontainers.utility.MountableFile;

class ClickHouseStoragePolicyApplierTests {

	private static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer(TestImages.CLICKHOUSE)
		.withCopyFileToContainer(MountableFile.forClasspathResource("clickhouse/tiered-storage.xml"),
			"/etc/clickhouse-server/config.d/tiered-storage.xml");
	private static Client client;

	@BeforeAll
	static void startContainer() {
		CLICKHOUSE.start();
		client = new Client.Builder()
			.addEndpoint(CLICKHOUSE.getHttpUrl())
			.setUsername(CLICKHOUSE.getUsername())
			.setPassword(CLICKHOUSE.getPassword())
			.setDefaultDatabase(CLICKHOUSE.getDatabaseName())
			.build();
	}

	@AfterAll
	static void stopContainer() {
		client.close();
		CLICKHOUSE.stop();
	}

	@BeforeEach
	void freshSchema() {
		for (String name : List.of("events_hourly_mv", "events_hourly", "events", "schema_migrations", ClickHouseMigrator.LOCK_TABLE)) {
			client.execute("DROP TABLE IF EXISTS " + name).join();
		}
		new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN).migrate();
	}

	private static String policyOf(String table) {
		return client.queryAll("SELECT storage_policy FROM system.tables WHERE database = currentDatabase() "
			+ "AND name = '" + table + "'").get(0).getString("storage_policy");
	}

	@Test
	void emptyPolicyChangesNothing() {
		new ClickHouseStoragePolicyApplier(client, "").apply();

		assertThat(policyOf("events")).isEqualTo("default");
	}

	@Test
	void appliesPolicyToEventsOnlyAndIsIdempotent() {
		ClickHouseStoragePolicyApplier applier = new ClickHouseStoragePolicyApplier(client, "prism_tiered");
		applier.apply();
		applier.apply();

		assertThat(policyOf("events")).isEqualTo("prism_tiered");
		assertThat(policyOf("events_hourly")).isEqualTo("default");
	}

	@Test
	void unknownPolicyFailsWithClearMessage() {
		assertThatThrownBy(() -> new ClickHouseStoragePolicyApplier(client, "missing_policy").apply())
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("'missing_policy' is not defined on the server");
		assertThat(policyOf("events")).isEqualTo("default");
	}

	@Test
	void rejectsInvalidName() {
		assertThatThrownBy(() -> new ClickHouseStoragePolicyApplier(client, "x'; DROP TABLE events").apply())
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("prism.clickhouse.storage-policy");
	}
}
