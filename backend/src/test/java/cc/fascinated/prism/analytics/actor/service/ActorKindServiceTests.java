package cc.fascinated.prism.analytics.actor.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class ActorKindServiceTests extends IntegrationTestBase {

	private static final String READER_RULES = "{\"version\":1,\"kind\":\"reader\",\"label\":\"Reader\","
		+ "\"keyKinds\":[\"PUBLIC\"],\"identity\":{\"field\":\"reader_id\",\"format\":\"TEXT\"},\"required\":{},"
		+ "\"partition\":null,\"mode\":\"INACTIVITY\",\"streams\":[],\"inactivitySeconds\":600,"
		+ "\"activity\":[\"page_view\"],\"acquisition\":[]}";

	@Autowired
	private ActorBuildService buildService;
	@Autowired
	private ActorKindService actorKinds;
	@Autowired
	private ActorKindRepository actorKindRepository;
	@Autowired
	private PlatformTransactionManager transactionManager;
	@Autowired
	private Client client;

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	@Test
	void regressionRolledBackKindCannotInstallActivityNames() {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 30, false);
		new TransactionTemplate(transactionManager).executeWithoutResult((status) -> {
			actorKinds.ensureGeneric(projectId);
			status.setRollbackOnly();
		});

		assertThat(client.queryAll("""
			SELECT event_name FROM actor_activity_names WHERE project_id = {projectId:UUID}
			""", Map.of("projectId", projectId.toString()))).isEmpty();
	}

	@Test
	void regressionFirstBuildInstallsTheNewMinecraftKindsFirstTouches() throws Exception {
		Account owner = accounts().signUp();
		UUID projectId = ProjectFixtures.createProject(owner, accounts().createOrg(owner), "minecraft", "minecraft",
			null, "minecraft");
		long timestamp = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli();
		ActorFixtures.insertEvent(client, projectId, "player", "network.join", "first-player", timestamp,
			timestamp, "{\"join_host\":\"first.example\"}");

		assertThat(buildService.runBatch(ActorBuildService.KINDS_PER_RUN))
			.filteredOn((result) -> result.projectId().equals(projectId) && result.kind().equals("player"))
			.singleElement().satisfies((result) -> assertThat(result.publishedRevision()).isEqualTo(1));
		assertThat(client.queryAll("""
			SELECT count() AS touches FROM actor_first_touch
			WHERE project_id = {projectId:UUID} AND actor_kind = 'player' AND dimension = 'join_host'
			""", Map.of("projectId", projectId.toString())).getFirst().getLong("touches")).isPositive();
	}

	@Test
	void regressionPublishedActivityEditUpdatesAndBackfillsTheDailyGate() throws Exception {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 30, false);
		String changed = READER_RULES.replace("[\"page_view\"]", "[\"page_view\",\"web.interaction\"]");
		new TransactionTemplate(transactionManager).executeWithoutResult((status) -> {
			assertThat(actorKindRepository.insertIfAbsent(projectId, "reader", READER_RULES)).isEqualTo(1);
			assertThat(actorKindRepository.stagePendingRules(projectId, "reader", 1, changed)).isEqualTo(1);
		});
		long timestamp = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli();
		ActorFixtures.insertEvent(client, projectId, "reader", "web.interaction", "before-edit", timestamp, timestamp, "{}");

		assertThat(buildService.runBatch(ActorBuildService.KINDS_PER_RUN))
			.filteredOn((result) -> result.projectId().equals(projectId) && result.kind().equals("reader"))
			.singleElement().satisfies((result) -> assertThat(result.publishedRevision()).isEqualTo(1));
		ActorFixtures.insertEvent(client, projectId, "reader", "web.interaction", "after-edit", timestamp + 1000,
			timestamp + 1000, "{}");

		assertThat(client.queryAll("""
			SELECT DISTINCT actor_id FROM actor_day
			WHERE project_id = {projectId:UUID} AND actor_kind = 'reader' AND event_name = 'web.interaction'
			""", Map.of("projectId", projectId.toString())))
			.extracting((row) -> row.getString("actor_id")).containsExactlyInAnyOrder("before-edit", "after-edit");
	}
}
