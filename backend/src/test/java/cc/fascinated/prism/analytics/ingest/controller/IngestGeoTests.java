package cc.fascinated.prism.analytics.ingest.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IngestClient.Response;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.ProjectFixtures.Seeded;
import cc.fascinated.prism.support.SyntheticCountryDatabase;
import cc.fascinated.prism.support.SyntheticCountryDatabase.Network;
import com.clickhouse.client.api.Client;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

class IngestGeoTests extends IntegrationTestBase {

	/** A registered Minecraft server, so events that name it pass the managed-key check. */
	private static final String SERVER_ID = "018f3c2a-7b8c-7d4e-9f10-0123456789ab";

	/** A documentation-range address that the synthetic database maps to AU. The sentinel must never be stored. */
	private static final String SENTINEL_ADDRESS = "203.0.113.77";
	private static final String PLAYER = "0b5e7a10-0000-4000-8000-000000000001";
	private static final Path GEO_DIRECTORY = createGeoDirectory();

	@Autowired
	private Client clickHouse;
	@Autowired
	private PackRegistry packRegistry;
	@Autowired
	private JsonMapper jsonMapper;

	/**
	 * Writes a fresh country database before the application context starts, so the lookup finds it at startup.
	 *
	 * @return the temporary geo directory
	 */
	private static Path createGeoDirectory() {
		try {
			Path directory = Files.createTempDirectory("prism-geo-test");
			SyntheticCountryDatabase.write(directory.resolve("country.mmdb"), "GeoLite2-Country",
				Instant.now().getEpochSecond(), List.of(new Network("203.0.113.0/24", "AU")));
			return directory;
		} catch (IOException failure) {
			throw new IllegalStateException("Could not write the test geography database", failure);
		}
	}

	@DynamicPropertySource
	static void geoProperties(DynamicPropertyRegistry registry) {
		registry.add("prism.geo.directory", GEO_DIRECTORY::toString);
		registry.add("prism.geo.license-key", () -> "test-key");
		registry.add("prism.geo.account-id", () -> "1");
	}

	private IngestClient ingest() {
		return new IngestClient(port);
	}

	private Seeded minecraftProject() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		jdbcTemplate.update("UPDATE projects SET type = 'minecraft' WHERE id = ?", seeded.projectId());
		var rules = packRegistry.require("minecraft").presets().get("minecraft");
		jdbcTemplate.update("INSERT INTO actor_kinds (project_id, kind, rules) VALUES (?, ?, CAST(? AS jsonb))",
			seeded.projectId(), rules.kind(), jsonMapper.writeValueAsString(rules));
		String secretKey = ProjectFixtures.apiKey(jdbcTemplate, seeded.projectId(), null, "SECRET", false,
			new String[0]).key();
		Reply registered = new BrowserClient(port).withHeader("Authorization", "Bearer " + secretKey)
			.put("/api/v1/servers/" + SERVER_ID + "/registration",
				"{\"name\":\"lobby\",\"software\":\"paper\",\"plugin_version\":\"1.0.0\",\"game_version\":\"1.21.4\"}");
		assertThat(registered.status()).as(String.valueOf(registered.body())).isEqualTo(200);
		return seeded;
	}

	private static String batch(String event) {
		return "{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\"" + Instant.now() + "\",\"events\":[" + event
			+ "]}";
	}

	private long count(String sql) {
		return clickHouse.queryAll(sql).get(0).getLong(1);
	}

	@Test
	void secretNetworkJoinStoresTheCountryAndNeverTheAddress() throws Exception {
		Seeded seeded = minecraftProject();
		String event = "{\"event_name\":\"network.join\",\"actor_kind\":\"player\",\"actor_id\":\"" + PLAYER + "\","
			+ "\"client_ip\":\"" + SENTINEL_ADDRESS + "\",\"properties\":{\"player_uuid\":\"" + PLAYER + "\",\"player_name\":\"Steve\",\"server\":\"018f3c2a-7b8c-7d4e-9f10-0123456789ab\",\"layer\":\"proxy\",\"platform\":\"java\"}}";

		Response response = ingest().post(seeded.key(), batch(event));

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("rejected").size()).isZero();
		assertThat(response.body().toString()).doesNotContain(SENTINEL_ADDRESS);
		assertThat(count("SELECT count() FROM events WHERE project_id = '" + seeded.projectId()
			+ "' AND event_name = 'network.join' AND toString(properties.country) = 'AU'")).isEqualTo(1);
		assertThat(count("SELECT count() FROM events WHERE project_id = '" + seeded.projectId()
			+ "' AND positionCaseInsensitive(toString(properties), '" + SENTINEL_ADDRESS + "') > 0")).isZero();
	}

	@Test
	void publicKeyCannotSendClientIp() throws Exception {
		Seeded seeded = minecraftProject();
		String publicKey = ProjectFixtures.apiKey(jdbcTemplate, seeded.projectId(), null, "PUBLIC", false,
			new String[] {"https://app.example.com"}).key();
		String event = "{\"event_name\":\"network.join\",\"actor_kind\":\"player\",\"actor_id\":\"" + PLAYER + "\","
			+ "\"client_ip\":\"" + SENTINEL_ADDRESS + "\",\"properties\":{\"player_uuid\":\"" + PLAYER + "\",\"player_name\":\"Steve\",\"server\":\"018f3c2a-7b8c-7d4e-9f10-0123456789ab\",\"layer\":\"proxy\",\"platform\":\"java\"}}";

		Response response = ingest().post(publicKey, batch(event), "Origin", "https://app.example.com");

		assertThat(response.body().get("rejected").get(0).get("code").asString()).isEqualTo("invalid_actor_context");
		assertThat(response.body().toString()).doesNotContain(SENTINEL_ADDRESS);
		assertThat(count("SELECT count() FROM events WHERE project_id = '" + seeded.projectId() + "'")).isZero();
	}

	@Test
	void clientIpIsRejectedOnEventsThatDoNotDeclareIt() throws Exception {
		Seeded seeded = minecraftProject();
		String event = "{\"event_name\":\"player.heartbeat\",\"actor_kind\":\"player\",\"actor_id\":\"" + PLAYER + "\","
			+ "\"client_ip\":\"" + SENTINEL_ADDRESS + "\"}";

		Response response = ingest().post(seeded.key(), batch(event));

		assertThat(response.body().get("rejected").get(0).get("code").asString()).isEqualTo("invalid_actor_context");
		assertThat(response.body().toString()).doesNotContain(SENTINEL_ADDRESS);
		assertThat(count("SELECT count() FROM events WHERE project_id = '" + seeded.projectId() + "'")).isZero();
	}
}
