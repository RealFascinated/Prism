package cc.fascinated.prism.support;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.common.security.HashUtils;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
		String key = "prism_" + UUID.randomUUID();
		jdbcTemplate.update("INSERT INTO api_keys (project_id, name, kind, key_prefix, key_hash, allowed_origins) "
			+ "VALUES (?, 'k', 'SECRET', 'prism_', ?, '{}')", projectId, HashUtils.sha256(key));
		String body = "{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\"" + Instant.now() + "\",\"events\":["
			+ String.join(",", events) + "]}";
		HttpResponse<String> response = HttpClient.newHttpClient().send(
			HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/ingest"))
				.header("Authorization", "Bearer " + key).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.body()).contains("\"accepted\":" + events.length);
	}
}
