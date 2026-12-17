package cc.fascinated.prism.analytics.actor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.clickhouse.migration.ClickHouseMigrator;
import cc.fascinated.prism.support.TestImages;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.clickhouse.ClickHouseContainer;

/**
 * Checks the V55 migration of {@code actor_sessions}: a plain MergeTree that keeps every version until cleanup, and a
 * constraint that refuses a session ending before it starts.
 */
class ActorSessionsMigrationTests {

	private static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer(TestImages.CLICKHOUSE);
	private static Client client;

	@BeforeAll
	static void migrate() {
		CLICKHOUSE.start();
		client = new Client.Builder()
			.addEndpoint(CLICKHOUSE.getHttpUrl())
			.setUsername(CLICKHOUSE.getUsername())
			.setPassword(CLICKHOUSE.getPassword())
			.setDefaultDatabase(CLICKHOUSE.getDatabaseName())
			.build();
		new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN).migrate();
	}

	@AfterAll
	static void stopContainer() {
		client.close();
		CLICKHOUSE.stop();
	}

	@Test
	void createsAPlainMergeTreeWithTheVersionKeyAndRetention() {
		String createStatement = client.queryAll("SHOW CREATE TABLE actor_sessions").get(0).getString(1);

		assertThat(createStatement)
			.contains("ENGINE = MergeTree")
			.doesNotContain("ReplacingMergeTree")
			.contains("PARTITION BY toYYYYMM(started_at)")
			.contains("ORDER BY (project_id, actor_kind, actor_id, scope, partition_key, started_at, publish_revision)")
			.contains("TTL started_at + toIntervalDay(retention_days)")
			.contains("ttl_only_drop_parts = 0");
	}

	@Test
	void refusesASessionThatEndsBeforeItStarts() {
		assertThatThrownBy(() -> insertSession("2026-01-01 00:10:00.000", "2026-01-01 00:00:00.000")
			.join()).hasMessageContaining("actor_sessions_ordered_bounds");
	}

	@Test
	void storesAVersionedSessionRow() {
		insertSession("2026-01-01 00:00:00.000", "2026-01-01 00:10:00.000").join();

		GenericRecord row = client.queryAll("SELECT publish_revision, connected_ranges, close_reason FROM actor_sessions")
			.get(0);
		assertThat(row.getLong("publish_revision")).isEqualTo(7);
		assertThat(row.getString("close_reason")).isEqualTo("quit");
	}

	private static CompletableFuture<?> insertSession(String startedAt, String endedAt) {
		return client.execute("INSERT INTO actor_sessions (project_id, actor_kind, actor_id, scope, partition_key, "
			+ "publish_revision, superseded, started_at, ended_at, written_at, connected_ranges, active_ranges, "
			+ "active_ms, close_reason, left_censored, estimated, incomplete, context, retention_days) VALUES "
			+ "('00000000-0000-0000-0000-000000000003', 'player', 'p1', 'partition', 'server-a', 7, 0, '" + startedAt
			+ "', '" + endedAt + "', now64(3), [(1767225600000, 1767226200000)], [], 0, 'quit', 0, 0, 0, '{}', 36500)");
	}
}
