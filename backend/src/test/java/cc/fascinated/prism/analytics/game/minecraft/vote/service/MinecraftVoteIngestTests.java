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
import tools.jackson.databind.JsonNode;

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

	private UUID minecraftProject(Account owner, String slug) throws Exception {
		UUID orgId = accounts().createOrg(owner);
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Network\",\"slug\":\"" + slug + "\",\"type\":\"minecraft\"}");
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

	private static JsonNode siteOf(Reply list, String site) {
		for (JsonNode node : list.body()) {
			if (node.get("site").asString().equals(site)) {
				return node;
			}
		}
		throw new AssertionError("No vote site " + site + " in " + list.body());
	}

	@Test
	void votesAreRecordedOnlyFromAnEnabledSitesReporter() throws Exception {
		Account owner = accounts().signUp();
		UUID projectId = minecraftProject(owner, "votes");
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
		assertThat(storedVotes(projectId)).isEqualTo(1);
	}

	@Test
	void firstVoteAddsMissingSiteAndLeavesExistingAndOtherProjectsUntouched() throws Exception {
		Account owner = accounts().signUp();
		UUID projectId = minecraftProject(owner, "auto-add");
		UUID otherProject = minecraftProject(owner, "auto-other");
		registerServer(projectId, REPORTER);
		registerServer(otherProject, REPORTER);
		String path = "/api/v1/projects/" + projectId + "/minecraft/vote-sites";
		assertThat(owner.client().post(path, "{\"site\":\"existing-list\",\"name\":\"Custom\",\"reporter_id\":\""
			+ REPORTER + "\",\"enabled\":true}").status()).isEqualTo(201);
		assertThat(send(projectId, vote("existing-list", REPORTER)).body().get("accepted").asInt()).isEqualTo(1);

		assertThat(send(projectId, vote("new-vote-list", REPORTER)).body().get("accepted").asInt()).isEqualTo(1);
		Reply afterFirst = owner.client().get(path);
		assertThat(afterFirst.body()).hasSize(2);
		JsonNode added = siteOf(afterFirst, "new-vote-list");
		assertThat(added.get("name").asString()).isEqualTo("new-vote-list");
		assertThat(added.get("reporter_id").asString()).isEqualTo(REPORTER);
		assertThat(added.get("enabled").asBoolean()).isTrue();
		assertThat(added.get("revision").asLong()).isEqualTo(1L);
		String addedId = added.get("id").asString();

		assertThat(send(projectId, vote("new-vote-list", REPORTER)).body().get("accepted").asInt()).isEqualTo(1);
		Reply afterRepeat = owner.client().get(path);
		assertThat(afterRepeat.body()).hasSize(2);
		JsonNode repeated = siteOf(afterRepeat, "new-vote-list");
		assertThat(repeated.get("id").asString()).isEqualTo(addedId);
		assertThat(repeated.get("revision").asLong()).isEqualTo(1L);
		JsonNode existing = siteOf(afterRepeat, "existing-list");
		assertThat(existing.get("name").asString()).isEqualTo("Custom");
		assertThat(existing.get("reporter_id").asString()).isEqualTo(REPORTER);
		assertThat(existing.get("enabled").asBoolean()).isTrue();
		assertThat(existing.get("revision").asLong()).isEqualTo(1L);

		assertThat(owner.client().get("/api/v1/projects/" + otherProject + "/minecraft/vote-sites").body()).isEmpty();
		assertThat(send(otherProject, vote("new-vote-list", REPORTER)).body().get("accepted").asInt()).isEqualTo(1);
		Reply otherSites = owner.client().get("/api/v1/projects/" + otherProject + "/minecraft/vote-sites");
		assertThat(otherSites.body()).hasSize(1);
		assertThat(siteOf(otherSites, "new-vote-list").get("id").asString()).isNotEqualTo(addedId);
		assertThat(owner.client().get(path).body()).hasSize(2);
	}

	@Test
	void removedSiteIsNotAddedByVotesButCanBeAddedBackExplicitly() throws Exception {
		Account owner = accounts().signUp();
		UUID projectId = minecraftProject(owner, "auto-removed");
		registerServer(projectId, REPORTER);
		String path = "/api/v1/projects/" + projectId + "/minecraft/vote-sites";
		Reply created = owner.client().post(path, "{\"site\":\"removed-list\",\"name\":\"Main\",\"reporter_id\":\""
			+ REPORTER + "\",\"enabled\":true}");
		assertThat(created.status()).isEqualTo(201);
		String siteId = created.body().get("id").asString();
		assertThat(owner.client().delete(path + "/" + siteId + "?expectedRevision=1").status()).isEqualTo(204);

		IngestClient.Response refused = send(projectId, vote("removed-list", REPORTER));
		assertThat(refused.body().get("rejected").get(0).get("code").asString())
			.isEqualTo("unregistered_managed_value");
		assertThat(owner.client().get(path).body()).isEmpty();
		assertThat(storedVotes(projectId)).isZero();

		Reply readded = owner.client().post(path, "{\"site\":\"removed-list\",\"name\":\"Back\",\"reporter_id\":\""
			+ REPORTER + "\",\"enabled\":true}");
		assertThat(readded.status()).isEqualTo(201);
		assertThat(readded.body().get("name").asString()).isEqualTo("Back");
		assertThat(send(projectId, vote("removed-list", REPORTER)).body().get("accepted").asInt()).isEqualTo(1);
		assertThat(storedVotes(projectId)).isEqualTo(1);
	}
}
