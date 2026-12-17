package cc.fascinated.prism.analytics.clickhouse.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.support.ClickHouseTestDatabase;
import cc.fascinated.prism.support.SharedClickHouse;
import com.clickhouse.client.api.Client;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ClickHouseStoragePolicyApplierTests {

	private static ClickHouseTestDatabase database;
	private static Client client;

	@BeforeAll
	static void migrateOnce() {
		database = ClickHouseTestDatabase.migrated(SharedClickHouse.tiered());
		client = database.client();
	}

	@AfterAll
	static void dropDatabase() {
		database.close();
	}

	private static String policyOf(Client client, String table) {
		return client.queryAll("SELECT storage_policy FROM system.tables WHERE database = currentDatabase() "
			+ "AND name = '" + table + "'").get(0).getString("storage_policy");
	}

	@Test
	void emptyPolicyChangesNothing() {
		new ClickHouseStoragePolicyApplier(client, "").apply();

		assertThat(policyOf(client, "events")).isEqualTo("default");
	}

	@Test
	void appliesPolicyToEventsOnlyAndIsIdempotent() {
		try (ClickHouseTestDatabase fresh = ClickHouseTestDatabase.migrated(SharedClickHouse.tiered())) {
			ClickHouseStoragePolicyApplier applier = new ClickHouseStoragePolicyApplier(fresh.client(), "prism_tiered");
			applier.apply();
			applier.apply();

			assertThat(policyOf(fresh.client(), "events")).isEqualTo("prism_tiered");
			assertThat(policyOf(fresh.client(), "events_hourly")).isEqualTo("default");
		}
	}

	@Test
	void unknownPolicyFailsWithClearMessage() {
		assertThatThrownBy(() -> new ClickHouseStoragePolicyApplier(client, "missing_policy").apply())
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("'missing_policy' is not defined on the server");
		assertThat(policyOf(client, "events")).isEqualTo("default");
	}

	@Test
	void rejectsInvalidName() {
		assertThatThrownBy(() -> new ClickHouseStoragePolicyApplier(client, "x'; DROP TABLE events").apply())
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("prism.clickhouse.storage-policy");
	}
}
