package cc.fascinated.prism.analytics.game.minecraft.vote.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MinecraftVoteIngestTests extends IntegrationTestBase {

	private static final String PLAYER = "0b5e7a10-0000-4000-8000-000000000031";
	private static final String REPORTER = "018f3c2a-7b8c-7d4e-9f10-0123456789ab";
	private static final String OTHER_SERVER = "018f3c2a-7b8c-7d4e-9f10-0123456789ac";

	@Autowired
	private Client clickHouse;

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	private UUID minecraftProject(Account owner) throws Exception {
		UUID orgId = accounts().createOrg(owner);
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Network\",\"slug\":\"votes\",\"type\":\"minecraft\"}");
		assertThat(created.status()).isEqualTo(201);
		return UUID.fromString(created.body().get("id").asString());
	}

	private void registerServer(UUID projectId, String serverId) throws Exception {
		String key = ProjectFixtures.secretKey(jdbcTemplate, projectId);
		Reply registered = new BrowserClient(port).withHeader("Authorization", "Bearer " + key)
			.put("/api/v1/servers/" + serverId + "/registration", "{\"name\":\"lobby\",\"software\":\"paper\","
				+ "\"plugin_version\":\"1.0.0\",\"game_version\":\"1.21.4\"}");
		assertThat(registered.status()).isEqualTo(200);
	}

	private static String vote(String site, String serverId) {
		return "{\"event_name\":\"player.vote\",\"actor_kind\":\"player\",\"actor_id\":\"" + PLAYER
			+ "\",\"properties\":{\"player_uuid\":\"" + PLAYER + "\",\"player_name\":\"Steve\",\"layer\":\"backend\","
			+ "\"server\":\"" + serverId + "\",\"site\":\"" + site + "\"}}";
	}

	private IngestClient.Response send(UUID projectId, String event) throws Exception {
		String key = ProjectFixtures.secretKey(jdbcTemplate, projectId);
		return new IngestClient(port).post(key, "{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\""
			+ Instant.now() + "\",\"events\":[" + event + "]}");
	}

	private long storedVotes(UUID projectId) {
		return clickHouse.queryAll("SELECT count() AS total FROM events WHERE project_id = '" + projectId
			+ "' AND event_name = 'player.vote'").getFirst().getLong("total");
	}

	@Test
	void votesAreRecordedOnlyFromAnEnabledSitesReporter() throws Exception {
		Account owner = accounts().signUp();
		UUID projectId = minecraftProject(owner);
		registerServer(projectId, REPORTER);
		registerServer(projectId, OTHER_SERVER);
		String path = "/api/v1/projects/" + projectId + "/minecraft/vote-sites";
		assertThat(owner.client().post(path, "{\"site\":\"example-vote-list\",\"name\":\"Main\",\"reporter_id\":\""
			+ REPORTER + "\",\"enabled\":true}").status()).isEqualTo(201);
		assertThat(owner.client().post(path, "{\"site\":\"disabled-list\",\"name\":\"Off\",\"reporter_id\":\""
			+ REPORTER + "\",\"enabled\":false}").status()).isEqualTo(201);

		IngestClient.Response accepted = send(projectId, vote("example-vote-list", REPORTER));
		assertThat(accepted.body().get("accepted").asInt()).isEqualTo(1);
		assertThat(send(projectId, vote("example-vote-list", OTHER_SERVER)).body().get("rejected").get(0)
			.get("code").asString()).isEqualTo("managed_value_owner_mismatch");
		assertThat(send(projectId, vote("disabled-list", REPORTER)).body().get("rejected").get(0)
			.get("code").asString()).isEqualTo("unregistered_managed_value");
		assertThat(send(projectId, vote("unknown-list", REPORTER)).body().get("rejected").get(0)
			.get("code").asString()).isEqualTo("unregistered_managed_value");
		assertThat(storedVotes(projectId)).isEqualTo(1);
	}
}
