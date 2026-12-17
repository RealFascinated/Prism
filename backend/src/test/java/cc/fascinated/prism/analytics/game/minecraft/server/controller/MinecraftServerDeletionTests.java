package cc.fascinated.prism.analytics.game.minecraft.server.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

import cc.fascinated.prism.analytics.clickhouse.maintenance.MetricDataMaintenance;
import cc.fascinated.prism.analytics.game.minecraft.server.service.MinecraftServerDeletionService;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.game.minecraft.server.task.MinecraftServerDeletionTasks;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IngestClient.Response;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MetricFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import com.clickhouse.client.api.Client;
import com.github.kagkarlsson.scheduler.SchedulerClient;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.json.JsonMapper;

class MinecraftServerDeletionTests extends IntegrationTestBase {

	private static final String PAPER_ID = "0190d7c2-6b1e-7a3f-8c00-000000000011";
	private static final String SECOND_PAPER_ID = "0190d7c2-6b1e-7a3f-8c00-000000000012";
	private static final String PLAYER = "0b5e7a10-0000-4000-8000-000000000011";

	@Autowired
	private Client clickHouse;
	@Autowired
	private SchedulerClient schedulerClient;
	@Autowired
	private MinecraftServerDeletionService deletionService;
	@Autowired
	private PackRegistry packRegistry;
	@Autowired
	private JsonMapper jsonMapper;
	@MockitoSpyBean
	private MetricDataMaintenance metricMaintenance;

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	private record MinecraftProject(Account owner, UUID projectId, String key) {
	}

	private MinecraftProject minecraftProject(String slug) throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Network\",\"slug\":\"" + slug + "\",\"type\":\"minecraft\"}");
		assertThat(created.status()).isEqualTo(201);
		UUID projectId = UUID.fromString(created.body().get("id").asString());
		var rules = packRegistry.require("minecraft").presets().get("minecraft");
		jdbcTemplate.update("INSERT INTO actor_kinds (project_id, kind, rules) VALUES (?, ?, CAST(? AS jsonb))",
			projectId, rules.kind(), jsonMapper.writeValueAsString(rules));
		String key = ProjectFixtures.apiKey(jdbcTemplate, projectId, null, "SECRET", false, new String[0]).key();
		return new MinecraftProject(owner, projectId, key);
	}

	private Reply register(MinecraftProject project, String serverId) throws Exception {
		return new BrowserClient(port).withHeader("Authorization", "Bearer " + project.key())
			.put("/api/v1/servers/" + serverId + "/registration", "{\"name\":\"lobby\",\"software\":\"paper\","
				+ "\"plugin_version\":\"1.0.0\",\"game_version\":\"1.21.4\"}");
	}

	private static String deletionPath(MinecraftProject project, String serverId) {
		return "/api/v1/projects/" + project.projectId() + "/minecraft/servers/" + serverId + "/deletion";
	}

	/**
	 * Requests the deletion and takes the scheduled run off the scheduler, so the test decides when each stage runs.
	 *
	 * @param project the project owning the server
	 * @param serverId the server being deleted
	 * @param name the name the caller sends
	 * @param revision the revision the caller last saw
	 * @return the reply
	 */
	private Reply requestDeletion(MinecraftProject project, String serverId, String name, long revision)
		throws Exception {
		Reply reply = project.owner().client().post(deletionPath(project, serverId),
			"{\"name\":\"" + name + "\",\"expected_revision\":" + revision + "}");
		if (reply.status() == 202) {
			schedulerClient.cancel(MinecraftServerDeletionTasks.DELETE_SERVER.instance(jobId(project, serverId).toString()).build());
		}
		return reply;
	}

	private UUID jobId(MinecraftProject project, String serverId) {
		return jdbcTemplate.queryForObject("SELECT deletion_job_id FROM minecraft_servers WHERE project_id = ? AND id = ?",
			UUID.class, project.projectId(), UUID.fromString(serverId));
	}

	/**
	 * Runs the deletion job until it completes, skipping the drain window by moving the request time back.
	 *
	 * @param project the project owning the server
	 * @param serverId the server being deleted
	 */
	private void finishDeletion(MinecraftProject project, String serverId) {
		jdbcTemplate.update("UPDATE minecraft_servers SET deletion_requested_at = deletion_requested_at - INTERVAL '2 minutes' "
			+ "WHERE project_id = ? AND id = ?", project.projectId(), UUID.fromString(serverId));
		assertThat(deletionService.run(project.projectId(), UUID.fromString(serverId), jobId(project, serverId)))
			.isEmpty();
	}

	private String deletionState(MinecraftProject project, String serverId) {
		return jdbcTemplate.queryForObject("SELECT deletion_state FROM minecraft_servers WHERE project_id = ? AND id = ?",
			String.class, project.projectId(), UUID.fromString(serverId));
	}

	private static String networkJoin(String serverId) {
		return "{\"event_name\":\"network.join\",\"actor_kind\":\"player\",\"actor_id\":\"" + PLAYER
			+ "\",\"properties\":{\"player_uuid\":\"" + PLAYER + "\",\"player_name\":\"Steve\",\"server\":\"" + serverId
			+ "\",\"layer\":\"proxy\",\"platform\":\"java\"}}";
	}

	private static String batch(String event) {
		return "{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\"" + Instant.now() + "\",\"events\":[" + event
			+ "]}";
	}

	private long count(String sql) {
		return clickHouse.queryAll(sql).getFirst().getLong("total");
	}

	private long eventsOf(UUID projectId, String serverId) {
		return count("SELECT count() AS total FROM events WHERE project_id = '" + projectId
			+ "' AND toString(properties.server) = '" + serverId + "'");
	}

	@Test
	void deletionRemovesOnlyTheServersEventsAndMetricsInItsProject() throws Exception {
		MinecraftProject project = minecraftProject("delete-scope");
		MinecraftProject other = minecraftProject("delete-other");
		long revision = register(project, PAPER_ID).body().get("revision").asLong();
		register(project, SECOND_PAPER_ID);
		register(other, PAPER_ID);
		Instant end = Instant.now();
		IngestClient ingest = new IngestClient(port);
		ingest.post(project.key(), batch(networkJoin(PAPER_ID)));
		ingest.post(project.key(), batch(networkJoin(SECOND_PAPER_ID)));
		ingest.post(project.key(), MetricFixtures.batch(List.of(
			MetricFixtures.counter("players", Map.of("server", PAPER_ID), end, 3),
			MetricFixtures.counter("players", Map.of("server", SECOND_PAPER_ID), end, 1))));
		ingest.post(other.key(), batch(networkJoin(PAPER_ID)));

		assertThat(requestDeletion(project, PAPER_ID, "lobby", revision).status()).isEqualTo(202);
		finishDeletion(project, PAPER_ID);

		assertThat(deletionState(project, PAPER_ID)).isEqualTo("DELETED");
		assertThat(eventsOf(project.projectId(), PAPER_ID)).isZero();
		assertThat(eventsOf(project.projectId(), SECOND_PAPER_ID)).isEqualTo(1);
		assertThat(eventsOf(other.projectId(), PAPER_ID)).isEqualTo(1);
		assertThat(count("SELECT count() AS total FROM metric_samples WHERE project_id = '" + project.projectId()
			+ "'")).isEqualTo(1);
		assertThat(count("SELECT count() AS total FROM metric_series WHERE project_id = '" + project.projectId()
			+ "' AND labels['server'] = '" + PAPER_ID + "'")).isZero();
	}

	@Test
	void deletionResumesAfterAStageFails() throws Exception {
		MinecraftProject project = minecraftProject("delete-resume");
		long revision = register(project, PAPER_ID).body().get("revision").asLong();
		new IngestClient(port).post(project.key(), batch(networkJoin(PAPER_ID)));
		requestDeletion(project, PAPER_ID, "lobby", revision);
		jdbcTemplate.update("UPDATE minecraft_servers SET deletion_requested_at = deletion_requested_at - INTERVAL '2 minutes' "
			+ "WHERE project_id = ? AND id = ?", project.projectId(), UUID.fromString(PAPER_ID));
		doThrow(new IllegalStateException("ClickHouse went away"))
			.doCallRealMethod().when(metricMaintenance).deleteSeries(any(), any(), any());

		assertThatThrownBy(() -> deletionService.run(project.projectId(),
			UUID.fromString(PAPER_ID), jobId(project, PAPER_ID))).isInstanceOf(IllegalStateException.class);
		assertThat(deletionState(project, PAPER_ID)).isEqualTo("DELETING");
		assertThat(jdbcTemplate.queryForObject("SELECT last_error_code FROM minecraft_servers WHERE project_id = ? AND id = ?",
			String.class, project.projectId(), UUID.fromString(PAPER_ID))).isEqualTo("deletion_failed");

		assertThat(deletionService.run(project.projectId(), UUID.fromString(PAPER_ID), jobId(project, PAPER_ID)))
			.isEmpty();
		assertThat(deletionState(project, PAPER_ID)).isEqualTo("DELETED");
		assertThat(eventsOf(project.projectId(), PAPER_ID)).isZero();
	}

	@Test
	void ingestRefusesEventsForAServerBeingDeleted() throws Exception {
		MinecraftProject project = minecraftProject("delete-refuse");
		long revision = register(project, PAPER_ID).body().get("revision").asLong();
		requestDeletion(project, PAPER_ID, "lobby", revision);

		Response response = new IngestClient(port).post(project.key(),
			batch(networkJoin(PAPER_ID)));

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("accepted").asInt()).isZero();
		assertThat(response.body().get("rejected").get(0).get("code").asString()).isEqualTo("server_deleted");
		assertThat(eventsOf(project.projectId(), PAPER_ID)).isZero();
	}

	@Test
	void registrationOfADeletedServerIsRefused() throws Exception {
		MinecraftProject project = minecraftProject("delete-register");
		long revision = register(project, PAPER_ID).body().get("revision").asLong();
		requestDeletion(project, PAPER_ID, "lobby", revision);
		finishDeletion(project, PAPER_ID);

		assertProblem(register(project, PAPER_ID), 409, "server_deleted");
	}

	@Test
	void deletionRequestWithAWrongNameIsRefused() throws Exception {
		MinecraftProject project = minecraftProject("delete-name");
		long revision = register(project, PAPER_ID).body().get("revision").asLong();

		assertProblem(requestDeletion(project, PAPER_ID, "survival", revision), 400,
			"server_name_mismatch");
		assertThat(deletionState(project, PAPER_ID)).isEqualTo("ACTIVE");
	}

	@Test
	void repeatedDeletionRequestKeepsTheSameJob() throws Exception {
		MinecraftProject project = minecraftProject("delete-repeat");
		long revision = register(project, PAPER_ID).body().get("revision").asLong();
		requestDeletion(project, PAPER_ID, "lobby", revision);
		UUID firstJob = jobId(project, PAPER_ID);

		assertThat(requestDeletion(project, PAPER_ID, "lobby", revision).status()).isEqualTo(202);

		assertThat(jobId(project, PAPER_ID)).isEqualTo(firstJob);
	}
}
