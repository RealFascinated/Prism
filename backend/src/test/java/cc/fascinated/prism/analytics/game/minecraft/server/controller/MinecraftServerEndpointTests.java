package cc.fascinated.prism.analytics.game.minecraft.server.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.Scope;
import cc.fascinated.prism.analytics.actor.service.session.SessionRow;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import cc.fascinated.prism.analytics.game.minecraft.MinecraftProjects;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MetricFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.SessionFixtures;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class MinecraftServerEndpointTests extends IntegrationTestBase {

	private static final String PAPER_ID = "0190d7c2-6b1e-7a3f-8c00-000000000001";
	private static final String SECOND_PAPER_ID = "0190d7c2-6b1e-7a3f-8c00-000000000002";
	private static final String THIRD_PAPER_ID = "0190d7c2-6b1e-7a3f-8c00-000000000003";
	private static final String VELOCITY_ID = "0190d7c2-6b1e-7a3f-8c00-0000000000f0";
	private static final String SECOND_VELOCITY_ID = "0190d7c2-6b1e-7a3f-8c00-0000000000f1";

	@Autowired
	private Client clickHouse;

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	private record MinecraftProject(Account owner, UUID orgId, UUID projectId, String key) {
	}

	private MinecraftProject minecraftProject(String slug) throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Network\",\"slug\":\"" + slug + "\",\"type\":\"minecraft\"}");
		assertThat(created.status()).isEqualTo(201);
		UUID projectId = UUID.fromString(created.body().get("id").asString());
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

	/**
	 * Stores one version of a player partition session, as publication would, so the unlinked list has names to read.
	 *
	 * @param projectId the project
	 * @param partitionKey the partition key: a server ID or an unresolved proxy backend name
	 * @param revision the publish revision of the version
	 * @param superseded whether the version is a tombstone
	 */
	private void storePlayerPartition(UUID projectId, String partitionKey, long revision, boolean superseded) {
		long start = SessionFixtures.BASE;
		SessionFixtures.insertStoredSessions(clickHouse, List.of(new SessionRow(projectId, MinecraftProjects.PLAYER_KIND,
			"player-1", "network", Scope.PARTITION, partitionKey, revision, superseded, start, start + 60_000,
			start + 60_000, List.of(new Range(start, start + 60_000)), List.of(), 0L, CloseReason.QUIT, false, false,
			false, Map.of(), SessionFixtures.RETENTION_DAYS)));
	}

	@Test
	void registrationCreatesOneRowAndKeepsFirstSeenAcrossRepeats() throws Exception {
		MinecraftProject project = minecraftProject("net");

		Reply first = register(project.key(), PAPER_ID, backendBody("lobby-1", null, null));
		assertThat(first.status()).isEqualTo(200);
		Reply second = register(project.key(), PAPER_ID, backendBody("lobby-2", null, null));
		assertThat(second.status()).isEqualTo(200);

		assertThat(serverRowCount(project.projectId(), PAPER_ID)).isEqualTo(1);
		assertThat(second.body().get("id").asString()).isEqualTo(PAPER_ID);
		assertThat(second.body().get("name").asString()).isEqualTo("lobby-2");
		assertThat(second.body().get("first_seen").asString()).isEqualTo(first.body().get("first_seen").asString());
		assertThat(Instant.parse(second.body().get("last_seen").asString()))
			.isAfterOrEqualTo(Instant.parse(first.body().get("last_seen").asString()));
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
	void secretKeyRegistersAndMissingPublicRevokedOrBodyProjectIsRefused() throws Exception {
		MinecraftProject project = minecraftProject("keys");
		String publicKey = ProjectFixtures.apiKey(jdbcTemplate, project.projectId(), null, "PUBLIC", false,
			new String[] {"https://example.com"}).key();
		String revokedKey = ProjectFixtures.apiKey(jdbcTemplate, project.projectId(), null, "SECRET", true,
			new String[0]).key();
		String body = backendBody("lobby-1", null, null);

		assertProblem(new BrowserClient(port).put("/api/v1/servers/" + PAPER_ID + "/registration", body), 401,
			"invalid_key");
		assertProblem(register(publicKey, PAPER_ID, body), 401, "invalid_key");
		assertProblem(register(revokedKey, PAPER_ID, body), 401, "invalid_key");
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
		assertProblem(register(project.key(), PAPER_ID, backendBody("", null, null)), 400, "validation_failed");
		assertProblem(register(project.key(), PAPER_ID, backendBody("a\\u0007b", null, null)), 400,
			"invalid_registration");
		assertProblem(register(project.key(), PAPER_ID, "{\"name\":\"lobby\",\"software\":\"spigot\","
			+ "\"plugin_version\":\"1.0.0\",\"game_version\":\"1.21.4\"}"), 400, "invalid_registration");
		assertProblem(register(project.key(), PAPER_ID, "{\"name\":\"lobby\",\"software\":\"paper\","
			+ "\"plugin_version\":\"1.0.0\"}"), 400, "invalid_registration");
	}

	@Test
	void registrationRefusesUnknownProxyAndSameNameDifferentIdsAreBothKept() throws Exception {
		MinecraftProject project = minecraftProject("links");
		register(project.key(), PAPER_ID, backendBody("lobby", null, null));
		register(project.key(), SECOND_PAPER_ID, backendBody("lobby", null, null));

		assertProblem(register(project.key(), PAPER_ID, backendBody("lobby", SECOND_PAPER_ID, "lobby-1")), 400,
			"invalid_server_link");
		Reply listed = project.owner().client().get("/api/v1/projects/" + project.projectId() + "/minecraft/servers");
		assertThat(listed.status()).isEqualTo(200);
		assertThat(listed.body()).hasSize(2);
	}

	@Test
	void movedProxyLinkResolvesToTheNewProxyAndKeepsOnePendingPlayerRepublish() throws Exception {
		MinecraftProject project = minecraftProject("moved");
		assertThat(register(project.key(), VELOCITY_ID, proxyBody("proxy")).status()).isEqualTo(200);
		assertThat(register(project.key(), SECOND_VELOCITY_ID, proxyBody("proxy-2")).status()).isEqualTo(200);
		Reply enabled = project.owner().client().put("/api/v1/projects/" + project.projectId() + "/actor-kinds/player",
			"{\"expectedRevision\":0,\"preset\":\"minecraft\"}");
		assertThat(enabled.status()).isEqualTo(200);

		assertThat(register(project.key(), PAPER_ID, backendBody("lobby", VELOCITY_ID, "lobby-1")).status())
			.isEqualTo(200);
		Long revisionAfterLink = jdbcTemplate.queryForObject("SELECT revision FROM actor_kinds WHERE project_id = ? "
			+ "AND kind = 'player'", Long.class, project.projectId());
		assertThat(revisionAfterLink).isEqualTo(2L);

		assertThat(register(project.key(), PAPER_ID, backendBody("lobby", SECOND_VELOCITY_ID, "lobby-1")).status())
			.isEqualTo(200);
		// The first link's pending republish has not been published yet, so the move does not stage a second one; that
		// publication reads the moved link when it runs.
		Long revisionAfterMove = jdbcTemplate.queryForObject("SELECT revision FROM actor_kinds WHERE project_id = ? "
			+ "AND kind = 'player'", Long.class, project.projectId());
		assertThat(revisionAfterMove).isEqualTo(2L);

		assertThat(register(project.key(), PAPER_ID, backendBody("lobby", null, null)).status()).isEqualTo(200);
		Long revisionAfterPlainRegistration = jdbcTemplate.queryForObject("SELECT revision FROM actor_kinds WHERE "
			+ "project_id = ? AND kind = 'player'", Long.class, project.projectId());
		assertThat(revisionAfterPlainRegistration).isEqualTo(2L);
		String linkedBackend = jdbcTemplate.queryForObject("SELECT proxy_backend FROM minecraft_servers WHERE "
			+ "project_id = ? AND id = ?", String.class, project.projectId(), UUID.fromString(PAPER_ID));
		assertThat(linkedBackend).isEqualTo("lobby-1");
	}

	@Test
	void serverOfOneKindCannotRegisterAsTheOther() throws Exception {
		MinecraftProject project = minecraftProject("kinds");
		register(project.key(), PAPER_ID, backendBody("lobby", null, null));

		assertProblem(register(project.key(), PAPER_ID, proxyBody("lobby")), 409, "server_layer_conflict");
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
		assertProblem(project.owner().client().post(base + "/" + PAPER_ID + "/archive",
			"{\"expected_revision\":" + revision + "}"), 409, "server_archived");

		Reply restored = project.owner().client().post(base + "/" + PAPER_ID + "/restore",
			"{\"expected_revision\":" + archived.body().get("revision").asLong() + "}");
		assertThat(restored.status()).isEqualTo(200);
		assertThat(register(project.key(), PAPER_ID, backendBody("lobby", null, null)).status()).isEqualTo(200);
	}

	@Test
	void archivedProjectRefusesRegistrationAndWritesButStillListsServers() throws Exception {
		MinecraftProject project = minecraftProject("frozen");
		register(project.key(), PAPER_ID, backendBody("lobby", null, null));
		assertThat(project.owner().client().post("/api/v1/projects/" + project.projectId() + "/archive", null)
			.status()).isEqualTo(200);

		assertProblem(register(project.key(), PAPER_ID, backendBody("lobby", null, null)), 403, "project_archived");
		assertThat(project.owner().client().get("/api/v1/projects/" + project.projectId() + "/minecraft/servers")
			.body()).hasSize(1);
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

	@Test
	void listedServersCarryTheirProxyLinkAndUnlinkedNamesAreListed() throws Exception {
		MinecraftProject project = minecraftProject("unlinked");
		String base = "/api/v1/projects/" + project.projectId() + "/minecraft/servers";
		register(project.key(), VELOCITY_ID, proxyBody("proxy"));
		register(project.key(), SECOND_VELOCITY_ID, proxyBody("proxy-2"));
		register(project.key(), PAPER_ID, backendBody("lobby", VELOCITY_ID, "lobby-1"));
		register(project.key(), SECOND_PAPER_ID, backendBody("survival", SECOND_VELOCITY_ID, "lobby-1"));
		register(project.key(), THIRD_PAPER_ID, backendBody("skyblock", VELOCITY_ID, "lobby-4"));
		storePlayerPartition(project.projectId(), "lobby-1", 1, false);
		storePlayerPartition(project.projectId(), "lobby-2", 1, false);
		storePlayerPartition(project.projectId(), "lobby-3", 1, false);
		storePlayerPartition(project.projectId(), "lobby-3", 2, true);
		storePlayerPartition(project.projectId(), "lobby-4", 1, false);
		storePlayerPartition(project.projectId(), PAPER_ID, 1, false);

		Reply listed = project.owner().client().get(base);
		assertThat(listed.status()).isEqualTo(200);
		JsonNode lobby = listed.body().get(0);
		assertThat(lobby.get("id").asString()).isEqualTo(PAPER_ID);
		assertThat(lobby.get("proxy_id").asString()).isEqualTo(VELOCITY_ID);
		assertThat(lobby.get("proxy_backend").asString()).isEqualTo("lobby-1");

		Reply unlinked = project.owner().client().get(base + "/unlinked");
		assertThat(unlinked.status()).isEqualTo(200);
		assertThat(unlinked.body()).hasSize(2);
		assertThat(unlinked.body().get(0).asString()).isEqualTo("lobby-1");
		assertThat(unlinked.body().get(1).asString()).isEqualTo("lobby-2");
	}

	@Test
	void unlinkedBackendsRefuseOutsiders() throws Exception {
		MinecraftProject project = minecraftProject("unlinked-roles");
		Account outsider = accounts().signUp();

		assertProblem(outsider.client().get("/api/v1/projects/" + project.projectId() + "/minecraft/servers/unlinked"),
			404, "project_not_found");
	}

	@Test
	void outsidersAndViewersCannotWriteServers() throws Exception {
		MinecraftProject project = minecraftProject("roles");
		register(project.key(), PAPER_ID, backendBody("lobby", null, null));
		Account outsider = accounts().signUp();
		Account viewer = accounts().signUp();
		accounts().addOrgMember(project.orgId(), viewer, "MEMBER");
		ProjectFixtures.addProjectMember(jdbcTemplate, project.projectId(), project.orgId(), viewer, "VIEWER");
		String base = "/api/v1/projects/" + project.projectId() + "/minecraft/servers";

		assertProblem(outsider.client().get(base), 404, "project_not_found");
		assertThat(viewer.client().get(base).body()).hasSize(1);
		assertProblem(viewer.client().post(base + "/" + PAPER_ID + "/archive", "{\"expected_revision\":1}"), 403,
			"forbidden");
	}
}
