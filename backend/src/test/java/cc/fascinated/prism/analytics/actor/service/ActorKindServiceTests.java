package cc.fascinated.prism.analytics.actor.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.ActorFixtures.GroupEvent;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.TestActorEngine;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class ActorKindServiceTests extends IntegrationTestBase {

	private static final String READER_RULES = "{\"version\":1,\"kind\":\"reader\",\"label\":\"Reader\","
		+ "\"keyKinds\":[\"PUBLIC\"],\"identity\":{\"field\":\"reader_id\",\"format\":\"TEXT\"},\"required\":{},"
		+ "\"partition\":null,\"mode\":\"INACTIVITY\",\"streams\":[],\"inactivitySeconds\":600,"
		+ "\"activity\":[\"page_view\"],\"acquisition\":[]}";
	private static final Instant BUILT_AT = Instant.parse("2026-12-10T12:00:00Z");

	@Autowired
	private ApplicationContext context;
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
	void regressionFirstBuildInstallsTheNewMinecraftKindsFirstTouches() throws Exception {
		Account owner = accounts().signUp();
		UUID projectId = ProjectFixtures.createProject(owner, accounts().createOrg(owner), "minecraft", "minecraft",
			null, "minecraft");
		long timestamp = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli();
		ActorFixtures.insertEvent(client, projectId, "player", "network.join", "first-player", timestamp,
			timestamp, "{\"join_host\":\"first.example\"}");

		new TestActorEngine(context, BUILT_AT).publish(projectId);

		assertThat(client.queryAll("""
			SELECT count() AS touches FROM actor_first_touch
			WHERE project_id = {projectId:UUID} AND actor_kind = 'player' AND dimension = 'join_host'
			""", Map.of("projectId", projectId.toString())).getFirst().getLong("touches")).isPositive();
	}

	/**
	 * Events stored before an edit of the activity names count under the edited rules too.
	 */
	@Test
	void regressionAnActivityEditCoversEventsFromBeforeAndAfterIt() throws Exception {
		Account owner = accounts().signUp();
		UUID projectId = ProjectFixtures.createProject(owner, accounts().createOrg(owner), "readers");
		new TransactionTemplate(transactionManager).executeWithoutResult((status) ->
			assertThat(actorKindRepository.insertIfAbsent(projectId, "reader", READER_RULES)).isEqualTo(1));
		long timestamp = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli();
		ActorFixtures.insertEvent(client, projectId, "reader", "web.interaction", "before-edit", timestamp, timestamp, "{}");
		TestActorEngine engine = new TestActorEngine(context, BUILT_AT);
		engine.publish(projectId);
		assertThat(readersOf(owner, projectId)).isZero();

		String changed = READER_RULES.replace("[\"page_view\"]", "[\"page_view\",\"web.interaction\"]");
		new TransactionTemplate(transactionManager).executeWithoutResult((status) ->
			assertThat(actorKindRepository.stagePendingRules(projectId, "reader", 1, changed)).isEqualTo(1));
		engine.settle();
		ActorFixtures.insertGroup(jdbcTemplate, client, projectId, "reader",
			List.of(new GroupEvent("web.interaction", "after-edit", timestamp + 1000, timestamp + 1000, "{}")));
		engine.settleFrom(BUILT_AT.plusSeconds(60));

		assertThat(readersOf(owner, projectId)).isEqualTo(2);
	}

	private static long readersOf(Account owner, UUID projectId) throws Exception {
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query", "{\"from\":\"2026-12-05T00:00:00Z\","
			+ "\"to\":\"2026-12-06T00:00:00Z\",\"source\":\"actors\",\"actor_kind\":\"reader\","
			+ "\"presence\":{\"measure\":\"retained_reach\"}}");
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body().get("presence").get("retained_reach").asLong();
	}
}
