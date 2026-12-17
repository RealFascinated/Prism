package cc.fascinated.prism.analytics.game.minecraft.domain.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MinecraftJoinDomainIngestTests extends IntegrationTestBase {

	private static final String PLAYER = "0b5e7a10-0000-4000-8000-000000000021";
	private static final String SERVER = "018f3c2a-7b8c-7d4e-9f10-0123456789ab";

	@Autowired
	private Client clickHouse;

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	private UUID minecraftProject(Account owner, String slug) throws Exception {
		UUID orgId = accounts().createOrg(owner);
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Network\",\"slug\":\"" + slug + "\",\"type\":\"minecraft\"}");
		assertThat(created.status()).isEqualTo(201);
		return UUID.fromString(created.body().get("id").asString());
	}

	/**
	 * Registers the server the joins name, so the server managed key accepts them.
	 */
	private void registerServer(UUID projectId) throws Exception {
		String key = ProjectFixtures.secretKey(jdbcTemplate, projectId);
		Reply registered = new BrowserClient(port).withHeader("Authorization", "Bearer " + key)
			.put("/api/v1/servers/" + SERVER + "/registration", "{\"name\":\"lobby\",\"software\":\"paper\","
				+ "\"plugin_version\":\"1.0.0\",\"game_version\":\"1.21.4\"}");
		assertThat(registered.status()).isEqualTo(200);
	}

	private static String listPath(UUID projectId) {
		return "/api/v1/projects/" + projectId + "/minecraft/domains";
	}

	/**
	 * A proxy network.join carrying the given host, or no host when {@code host} is {@code null}.
	 */
	private static String networkJoin(String host) {
		String hostField = host == null ? "" : ",\"join_host\":\"" + host + "\"";
		return "{\"event_name\":\"network.join\",\"actor_kind\":\"player\",\"actor_id\":\"" + PLAYER
			+ "\",\"properties\":{\"player_uuid\":\"" + PLAYER + "\",\"player_name\":\"Steve\",\"layer\":\"proxy\","
			+ "\"server\":\"" + SERVER + "\",\"platform\":\"java\"" + hostField + "}}";
	}

	private long count(String sql) {
		return clickHouse.queryAll(sql).getFirst().getLong("total");
	}

	@Test
	void joinsAreAlwaysCountedAndOnlyListedHostsAreRecorded() throws Exception {
		Account owner = accounts().signUp();
		UUID listing = minecraftProject(owner, "listing");
		UUID unlisting = minecraftProject(owner, "unlisting");
		assertThat(owner.client().post(listPath(listing), "{\"host\":\"play.example.com\"}").status()).isEqualTo(201);
		registerServer(listing);
		registerServer(unlisting);

		EventFixtures.ingest(port, jdbcTemplate, listing, networkJoin("Play.Example.com."), networkJoin("other.example"),
			networkJoin(null));
		EventFixtures.ingest(port, jdbcTemplate, unlisting, networkJoin("play.example.com"));

		assertThat(count("SELECT count() AS total FROM events WHERE project_id = '" + listing
			+ "' AND event_name = 'network.join'")).isEqualTo(3);
		assertThat(count("SELECT count() AS total FROM events WHERE project_id = '" + listing
			+ "' AND event_name = 'network.join' AND toString(properties.join_host) = 'play.example.com'"))
			.isEqualTo(1);
		assertThat(count("SELECT count() AS total FROM events WHERE project_id = '" + listing
			+ "' AND event_name = 'network.join' AND JSONHas(toString(properties), 'join_host')"))
			.isEqualTo(1);
		assertThat(count("SELECT count() AS total FROM events WHERE project_id = '" + unlisting
			+ "' AND JSONHas(toString(properties), 'join_host')")).isZero();
	}
}
