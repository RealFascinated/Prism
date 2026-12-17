package cc.fascinated.prism.analytics.actor;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.support.ClickHouseTestDatabase;
import com.clickhouse.client.api.Client;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Checks the V55 migration of {@code actor_sessions}: a constraint that refuses a session ending before it starts.
 */
class ActorSessionsMigrationTests {

	private static ClickHouseTestDatabase database;

	private static Client client;

	@BeforeAll
	static void migrate() {
		database = ClickHouseTestDatabase.shared();
		database.clear();
		client = database.client();
	}

	@Test
	void refusesASessionThatEndsBeforeItStarts() {
		assertThatThrownBy(() -> insertSession("2026-01-01 00:10:00.000", "2026-01-01 00:00:00.000")
			.join()).hasMessageContaining("actor_sessions_ordered_bounds");
	}

	private static CompletableFuture<?> insertSession(String startedAt, String endedAt) {
		return client.execute("INSERT INTO actor_sessions (project_id, actor_kind, actor_id, scope, partition_key, "
			+ "publish_revision, superseded, started_at, ended_at, written_at, connected_ranges, active_ranges, "
			+ "active_ms, close_reason, left_censored, estimated, incomplete, context, retention_days) VALUES "
			+ "('00000000-0000-0000-0000-000000000003', 'player', 'p1', 'partition', 'server-a', 7, 0, '" + startedAt
			+ "', '" + endedAt + "', now64(3), [(1767225600000, 1767226200000)], [], 0, 'quit', 0, 0, 0, '{}', 36500)");
	}
}
