package cc.fascinated.prism.analytics.game.minecraft.server.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MetricFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class MinecraftServerEndpointTests extends IntegrationTestBase {

	private static final String PAPER_ID = "0190d7c2-6b1e-7a3f-8c00-000000000001";
	private static final String SECOND_PAPER_ID = "0190d7c2-6b1e-7a3f-8c00-000000000002";
	private static final String VELOCITY_ID = "0190d7c2-6b1e-7a3f-8c00-0000000000f0";
	private static final String SECOND_VELOCITY_ID = "0190d7c2-6b1e-7a3f-8c00-0000000000f1";

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	private record MinecraftProject(Account owner, UUID orgId, UUID projectId, String key) {
	}

	private MinecraftProject minecraftProject(String slug) throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID projectId = ProjectFixtures.createProject(owner, orgId, "Network", slug, null, "minecraft");
		String key = ProjectFixtures.apiKey(jdbcTemplate, projectId, null, "SECRET", false, new String[0]).key();
		return new MinecraftProject(owner, orgId, projectId, key);
	}

	private Reply register(String key, String serverId, String body) throws Exception {
		return new BrowserClient(port).withHeader("Authorization", "Bearer " + key)
			.put("/api/v1/servers/" + serverId + "/registration", body);
	}

	private static String backendBody(String name, String proxyId, String backend) {
		String proxy = proxyId == null ? "" : ",\"proxy\":{\"id\":\"" + proxyId + "\",\"backend\":\"" + backend + "\"}";
		return "{\"name\":\"" + name + "\",\"software\":\"paper\",\"plugin_version\":\"1.0.0\","
			+ "\"game_version\":\"1.21.4\"" + proxy + "}";
	}

	private static String proxyBody(String name) {
		return "{\"name\":\"" + name + "\",\"software\":\"velocity\",\"plugin_version\":\"1.0.0\"}";
	}

	private Integer serverRowCount(UUID projectId, String serverId) {
		return jdbcTemplate.queryForObject("SELECT count(*) FROM minecraft_servers WHERE project_id = ? AND id = ?",
			Integer.class, projectId, UUID.fromString(serverId));
	}

	@Test
	void registrationCreatesOneRowAndKeepsFirstSeenAcrossRepeats() throws Exception {
		MinecraftProject project = minecraftProject("net");

		Reply first = register(project.key(), PAPER_ID, backendBody("lobby-1", null, null));
		assertThat(first.status()).isEqualTo(200);
		Reply second = register(project.key(), PAPER_ID, backendBody("lobby-2", null, null));
		assertThat(second.status()).isEqualTo(200);
		assertThat(second.body().get("name").asString()).isEqualTo("lobby-2");

		assertThat(serverRowCount(project.projectId(), PAPER_ID)).isEqualTo(1);
		assertThat(second.body().get("first_seen").asString()).isEqualTo(first.body().get("first_seen").asString());
	}

	@Test
	void renamedServerKeepsItsDisplayNameAcrossRegistrationsAndRejectsStaleEdits() throws Exception {
		MinecraftProject project = minecraftProject("rename");
		String path = "/api/v1/projects/" + project.projectId() + "/minecraft/servers/" + PAPER_ID + "/rename";
		register(project.key(), PAPER_ID, backendBody("lobby", null, null));
		BrowserClient client = project.owner().client();
		Reply renamed = client.post(path, "{\"expected_revision\":1,\"name\":\"Main Lobby\"}");
		assertThat(renamed.status()).isEqualTo(200);
		assertProblem(client.post(path, "{\"expected_revision\":1,\"name\":\"Stale\"}"), 409, "version_conflict");

		Reply refreshed = register(project.key(), PAPER_ID, backendBody("plugin-name", null, null));
		assertThat(refreshed.body().get("name").asString()).isEqualTo("Main Lobby");
	}

	private String serversPath(MinecraftProject project) {
		return "/api/v1/projects/" + project.projectId() + "/minecraft/servers";
	}

	private static String orderBody(String... serverIds) {
		return "{\"server_ids\":[\"" + String.join("\",\"", serverIds) + "\"]}";
	}

	private static List<String> names(JsonNode servers) {
		List<String> names = new ArrayList<>();
		servers.forEach((server) -> names.add(server.get("name").asString()));
		return names;
	}

	@Test
	void reorderedServersAreListedInTheSavedOrder() throws Exception {
		MinecraftProject project = minecraftProject("order");
		register(project.key(), PAPER_ID, backendBody("alpha", null, null));
		register(project.key(), SECOND_PAPER_ID, backendBody("beta", null, null));
		BrowserClient client = project.owner().client();

		Reply reordered = client.put(serversPath(project) + "/order", orderBody(SECOND_PAPER_ID, PAPER_ID));

		assertThat(reordered.status()).isEqualTo(204);
		assertThat(names(client.get(serversPath(project)).body())).containsExactly("beta", "alpha");
	}

	@Test
	void reorderRejectsServersOfAnotherProjectAndRepeatedIds() throws Exception {
		MinecraftProject project = minecraftProject("order-own");
		MinecraftProject other = minecraftProject("order-foreign");
		register(project.key(), PAPER_ID, backendBody("alpha", null, null));
		register(other.key(), SECOND_PAPER_ID, backendBody("beta", null, null));
		BrowserClient client = project.owner().client();

		assertProblem(client.put(serversPath(project) + "/order", orderBody(PAPER_ID, SECOND_PAPER_ID)), 400,
			"invalid_server_order");
		assertProblem(client.put(serversPath(project) + "/order", orderBody(PAPER_ID, PAPER_ID)), 400,
			"invalid_server_order");
	}

	@Test
	void serverRegisteredLaterIsListedAfterTheExistingOnes() throws Exception {
		MinecraftProject project = minecraftProject("order-new");
		register(project.key(), PAPER_ID, backendBody("zeta", null, null));
		register(project.key(), SECOND_PAPER_ID, backendBody("alpha", null, null));

		assertThat(names(project.owner().client().get(serversPath(project)).body())).containsExactly("zeta", "alpha");
	}

	@Test
	void concurrentRegistrationsOfOneServerWriteOneRow() throws Exception {
		MinecraftProject project = minecraftProject("race");
		ExecutorService executor = Executors.newFixedThreadPool(8);
		try {
			List<Callable<Reply>> attempts = java.util.stream.IntStream.range(0, 8)
				.<Callable<Reply>>mapToObj((index) -> () -> register(project.key(), PAPER_ID,
					backendBody("lobby-" + index, null, null)))
				.toList();
			for (java.util.concurrent.Future<Reply> future : executor.invokeAll(attempts)) {
				assertThat(future.get().status()).isEqualTo(200);
			}
		} finally {
			executor.shutdownNow();
		}
		assertThat(serverRowCount(project.projectId(), PAPER_ID)).isEqualTo(1);
	}

	@Test
	void secretKeyRegistersAndAPublicKeyIsRefused() throws Exception {
		MinecraftProject project = minecraftProject("keys");
		String publicKey = ProjectFixtures.apiKey(jdbcTemplate, project.projectId(), null, "PUBLIC", false,
			new String[] {"https://example.com"}).key();
		String body = backendBody("lobby-1", null, null);

		assertProblem(register(publicKey, PAPER_ID, body), 401, "invalid_key");
		Reply forgedProject = register(project.key(), PAPER_ID, body.replace("\"name\"",
			"\"project_id\":\"" + UUID.randomUUID() + "\",\"name\""));
		assertThat(forgedProject.status()).isEqualTo(200);
		assertThat(serverRowCount(project.projectId(), PAPER_ID)).isEqualTo(1);
	}

	@Test
	void registrationRejectsBadIdentityNamesAndVersions() throws Exception {
		MinecraftProject project = minecraftProject("bad");

		assertProblem(register(project.key(), "not-a-uuid", backendBody("lobby", null, null)), 400,
			"invalid_server_id");
		assertProblem(register(project.key(), "0190d7c2-6b1e-4a3f-8c00-000000000001", backendBody("lobby", null, null)),
			400, "invalid_server_id");
		assertProblem(register(project.key(), PAPER_ID, "{\"name\":\"lobby\",\"software\":\"spigot\","
			+ "\"plugin_version\":\"1.0.0\",\"game_version\":\"1.21.4\"}"), 400, "invalid_registration");
		assertProblem(register(project.key(), PAPER_ID, "{\"name\":\"lobby\",\"software\":\"paper\","
			+ "\"plugin_version\":\"1.0.0\"}"), 400, "invalid_registration");
	}

	@Test
	void registrationRefusalsAndSameNameServersAreBothKept() throws Exception {
		MinecraftProject project = minecraftProject("links");
		register(project.key(), PAPER_ID, backendBody("lobby", null, null));
		register(project.key(), SECOND_PAPER_ID, backendBody("lobby", null, null));

		assertProblem(register(project.key(), PAPER_ID, backendBody("lobby", SECOND_PAPER_ID, "lobby-1")), 400,
			"invalid_server_link");
		Reply listed = project.owner().client().get("/api/v1/projects/" + project.projectId() + "/minecraft/servers");
		assertThat(listed.status()).isEqualTo(200);
		assertThat(listed.body()).hasSize(2);
		assertProblem(register(project.key(), PAPER_ID, proxyBody("lobby")), 409, "server_layer_conflict");
	}

	@Test
	void regressionASecondInstallationSharingAProxyIdIsRefused() throws Exception {
		MinecraftProject project = minecraftProject("clone");
		String original = instanceBody("proxy", UUID.randomUUID());
		String clone = instanceBody("proxy", UUID.randomUUID());

		assertThat(register(project.key(), VELOCITY_ID, original).status()).isEqualTo(200);
		assertThat(register(project.key(), VELOCITY_ID, clone).status()).isEqualTo(200);
		assertProblem(register(project.key(), VELOCITY_ID, original), 409, "server_id_conflict");
		assertThat(register(project.key(), VELOCITY_ID, clone).status()).isEqualTo(200);
		assertThat(register(project.key(), VELOCITY_ID, instanceBody("renamed", UUID.randomUUID())).status())
			.isEqualTo(200);
	}

	private static String instanceBody(String name, UUID instanceId) {
		return proxyBody(name).replace("}", ",\"instance_id\":\"" + instanceId + "\"}");
	}

	@Test
	void regressionOnlyAChangedBackendNameRepublishesPlayerSessions() throws Exception {
		MinecraftProject project = minecraftProject("moved");
		assertThat(register(project.key(), VELOCITY_ID, proxyBody("proxy")).status()).isEqualTo(200);
		assertThat(register(project.key(), SECOND_VELOCITY_ID, proxyBody("proxy-2")).status()).isEqualTo(200);
		String revision = "SELECT revision FROM actor_kinds WHERE project_id = ? AND kind = 'player'";

		assertThat(register(project.key(), PAPER_ID, backendBody("lobby", VELOCITY_ID, "lobby-1")).status())
			.isEqualTo(200);
		assertThat(jdbcTemplate.queryForObject(revision, Long.class, project.projectId())).isEqualTo(2L);
		// A waiting republish absorbs later ones, so it is cleared to make the next one visible.
		jdbcTemplate.update("UPDATE actor_kinds SET pending_rules = NULL WHERE project_id = ?", project.projectId());

		assertThat(register(project.key(), PAPER_ID, backendBody("lobby", SECOND_VELOCITY_ID, "lobby-1")).status())
			.isEqualTo(200);
		assertThat(register(project.key(), PAPER_ID, backendBody("lobby", null, null)).status()).isEqualTo(200);
		assertThat(jdbcTemplate.queryForObject(revision, Long.class, project.projectId())).isEqualTo(2L);
		assertThat(jdbcTemplate.queryForObject("SELECT proxy_id FROM minecraft_servers WHERE project_id = ? AND id = ?",
			UUID.class, project.projectId(), UUID.fromString(PAPER_ID))).isEqualTo(UUID.fromString(SECOND_VELOCITY_ID));

		assertThat(register(project.key(), PAPER_ID, backendBody("lobby", SECOND_VELOCITY_ID, "lobby-2")).status())
			.isEqualTo(200);
		assertThat(jdbcTemplate.queryForObject(revision, Long.class, project.projectId())).isEqualTo(3L);
	}

	@Test
	void archivedServersHideFromTheActiveListAndRefuseRegistrationUntilRestored() throws Exception {
		MinecraftProject project = minecraftProject("archive");
		String base = "/api/v1/projects/" + project.projectId() + "/minecraft/servers";
		Reply registered = register(project.key(), PAPER_ID, backendBody("lobby", null, null));
		long revision = registered.body().get("revision").asLong();

		Reply archived = project.owner().client().post(base + "/" + PAPER_ID + "/archive",
			"{\"expected_revision\":" + revision + "}");
		assertThat(archived.status()).isEqualTo(200);
		assertThat(archived.body().get("archived_at").isNull()).isFalse();
		assertThat(project.owner().client().get(base).body()).isEmpty();
		assertThat(project.owner().client().get(base + "?archived=true").body()).hasSize(1);
		assertProblem(register(project.key(), PAPER_ID, backendBody("lobby", null, null)), 409, "server_archived");

		Reply restored = project.owner().client().post(base + "/" + PAPER_ID + "/restore",
			"{\"expected_revision\":" + archived.body().get("revision").asLong() + "}");
		assertThat(restored.status()).isEqualTo(200);
		assertThat(register(project.key(), PAPER_ID, backendBody("lobby", null, null)).status()).isEqualTo(200);
	}

	@Test
	void metricsLabelledWithAServerAreAcceptedOnlyWhileThatServerIsActive() throws Exception {
		MinecraftProject project = minecraftProject("labels");
		String base = "/api/v1/projects/" + project.projectId() + "/minecraft/servers";
		register(project.key(), PAPER_ID, backendBody("lobby", null, null));
		Reply archivedRegistration = register(project.key(), SECOND_PAPER_ID, backendBody("survival", null, null));
		assertThat(project.owner().client().post(base + "/" + SECOND_PAPER_ID + "/archive",
			"{\"expected_revision\":" + archivedRegistration.body().get("revision").asLong() + "}").status())
			.isEqualTo(200);
		String unknownServerId = UUID.randomUUID().toString();
		Instant end = Instant.now();

		IngestClient.Response response = new IngestClient(port).post(project.key(), MetricFixtures.batch(List.of(
			MetricFixtures.counter("players", Map.of("server", PAPER_ID), end, 3),
			MetricFixtures.counter("players", Map.of("server", SECOND_PAPER_ID), end, 1),
			MetricFixtures.counter("players", Map.of("server", unknownServerId), end, 2))));

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("accepted_metrics").asInt()).isEqualTo(1);
		assertThat(response.body().get("overflowed_metrics").asInt()).isZero();
		assertThat(response.body().get("rejected_metrics").get(0).get("index").asInt()).isEqualTo(1);
		assertThat(response.body().get("rejected_metrics").get(0).get("code").asString())
			.isEqualTo("unregistered_managed_value");
		assertThat(response.body().get("rejected_metrics").get(1).get("index").asInt()).isEqualTo(2);
		assertThat(response.body().get("rejected_metrics").get(1).get("code").asString())
			.isEqualTo("unregistered_managed_value");
	}
}
