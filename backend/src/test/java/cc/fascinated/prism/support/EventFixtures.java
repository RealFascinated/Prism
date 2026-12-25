package cc.fascinated.prism.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Sends events through the real ingest endpoint with a throwaway secret key, so tests read back what a client would
 * have stored.
 */
public final class EventFixtures {

	/**
	 * Ingests a batch into a project and asserts every event was accepted.
	 *
	 * @param port the port of the running application
	 * @param jdbcTemplate used to insert the API key
	 * @param projectId the project
	 * @param events the events as JSON objects
	 */
	public static void ingest(int port, JdbcTemplate jdbcTemplate, UUID projectId, String... events) throws Exception {
		String key = ProjectFixtures.secretKey(jdbcTemplate, projectId);
		String body = "{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\"" + Instant.now() + "\",\"events\":["
			+ String.join(",", events) + "]}";
		IngestClient.Response response = new IngestClient(port).post(key, body);
		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("accepted").asInt()).isEqualTo(events.length);
	}

	/**
	 * Writes event rows straight into ClickHouse, bypassing ingest, so a test can place rows at any timestamp (history)
	 * and send the same block twice (replay).
	 *
	 * @param client the ClickHouse client
	 * @param rows the rows as SQL value tuples: project, actor kind, event name, actor ID, timestamp, retention in days
	 */
	public static void insertStoredEvents(Client client, String... rows) {
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, retention_days) "
			+ SharedClickHouse.SYNCHRONOUS_INSERT + "VALUES "
			+ String.join(", ", rows)).join();
	}
}
