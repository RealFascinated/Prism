package cc.fascinated.prism.analytics.actor.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.document.LiveSessions;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.tile.TileStore;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.support.ActorFixtures.GroupEvent;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorKindFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.TestActorEngine;
import cc.fascinated.prism.support.TestClock;
import com.clickhouse.client.api.Client;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.ObjectMapper;

class EngineCleanupTests extends IntegrationTestBase {

	private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
	private static final String KIND = "player";
	private static final int ACTORS = 20;
	private static final int LATE_EVENTS = 5;

	@Autowired
	private ApplicationContext context;

	@Autowired
	private KindHeads heads;

	@Autowired
	private TileStore tileStore;

	@Autowired
	private LiveSessions liveSessions;

	@Autowired
	private ActorBuildProperties properties;

	@Autowired
	private ActorKindService actorKindService;

	@Autowired
	private PackRegistry packs;

	@Autowired
	private ObjectMapper mapper;

	@Autowired
	private Client client;

	@Test
	void aReplacedBuildIsRemovedOnceNoAnswerCanBeReadingIt() {
		TestActorEngine engine = new TestActorEngine(context, NOW);
		UUID rebuilt = builtProject(engine);
		UUID fenced = builtProject(engine);
		KindHead replaced = head(rebuilt);
		actorKindService.republish(rebuilt, KIND);
		engine.settle();
		assertThat(head(rebuilt).build()).isNotEqualTo(replaced.build());
		jdbcTemplate.update("UPDATE actor_kinds SET fenced = true WHERE project_id = ?", fenced);
		TestClock clock = new TestClock(NOW);
		EngineCleanup cleanup = new EngineCleanup(heads, tileStore, liveSessions, client, properties, clock);

		cleanup.run();
		clock.set(NOW.plus(properties.readerLifetime()).minusMillis(1));
		cleanup.run();
		assertThat(isStored(replaced)).isTrue();

		clock.set(NOW.plus(properties.readerLifetime()));
		cleanup.run();
		assertThat(rows("actor_history", replaced.generation())).isZero();
		assertThat(rows("actor_recent", replaced.recentGeneration())).isZero();
		assertThat(tileStore.builds()).doesNotContain(replaced.build()).contains(head(rebuilt).build(), head(fenced).build());
		assertThat(isStored(head(rebuilt))).isTrue();
		assertThat(isStored(head(fenced))).isTrue();
	}

	@Test
	void regressionEventsThatArriveLateRewriteOnlyTheirOwnActors() {
		UUID project = ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, 30, null);
		for (int actor = 0; actor < ACTORS; actor++) {
			ActorFixtures.insertVisit(client, project, KIND, "actor-" + actor, NOW.minusSeconds(200_000 + actor).toEpochMilli(), 60_000);
		}
		TestActorEngine engine = new TestActorEngine(context, NOW);
		engine.publish(project);
		long stored = rowsOf(project);

		for (int minute = 1; minute <= LATE_EVENTS; minute++) {
			Instant received = NOW.plusSeconds(minute * 60L);
			ActorFixtures.insertGroup(jdbcTemplate, client, project, KIND, List.of(new GroupEvent("network.join", "actor-0",
				NOW.minusSeconds(400_000 + minute * 3_600L).toEpochMilli(), received.toEpochMilli(), "{}")));
			engine.passAt(received);
		}

		assertThat(rowsOf(project) - stored).isEqualTo(LATE_EVENTS * stored / ACTORS);
	}

	@Test
	void regressionAQuietKindDoesNotKeepReplacedDocumentsPastRetention() {
		UUID project = ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, 30, null);
		ActorFixtures.insertVisit(client, project, KIND, "leaving", NOW.minus(Duration.ofDays(29)).toEpochMilli(), 60_000);
		ActorFixtures.insertVisit(client, project, KIND, "staying", NOW.minus(Duration.ofDays(3)).toEpochMilli(), 60_000);
		TestActorEngine engine = new TestActorEngine(context, NOW);
		engine.publish(project);

		engine.settleFrom(NOW.plus(Duration.ofDays(1)));

		KindHead head = head(project);
		assertThat(client.queryAll("SELECT DISTINCT actor_id FROM actor_history WHERE generation = " + head.generation())
			.stream().map((row) -> row.getString("actor_id"))).containsExactly("staying");
		assertThat(rows("actor_recent", head.recentGeneration())).isZero();
	}

	@Test
	void regressionAPartitionThatCannotBeDroppedDoesNotKeepTheRest() {
		TestActorEngine engine = new TestActorEngine(context, NOW);
		UUID project = builtProject(engine);
		KindHead replaced = head(project);
		actorKindService.republish(project, KIND);
		engine.settle();
		TestClock clock = new TestClock(NOW);
		Client failing = mock(Client.class, withSettings().stubOnly().defaultAnswer((call) -> {
			if (call.getMethod().getName().equals("execute")) {
				throw new IllegalStateException("simulated failure of a drop");
			}
			return call.getMethod().invoke(client, call.getArguments());
		}));
		EngineCleanup cleanup = new EngineCleanup(heads, tileStore, liveSessions, failing, properties, clock);

		cleanup.run();
		clock.set(NOW.plus(properties.readerLifetime()));
		assertThatThrownBy(cleanup::run).hasRootCauseMessage("simulated failure of a drop");

		assertThat(tileStore.builds()).doesNotContain(replaced.build()).contains(head(project).build());
	}

	private UUID builtProject(TestActorEngine engine) {
		UUID project = ActorKindFixtures.seedKindProject(jdbcTemplate, mapper, packs, 30, null);
		ActorFixtures.insertVisit(client, project, KIND, "actor", NOW.minusSeconds(200_000).toEpochMilli(), 60_000);
		engine.publish(project);
		return project;
	}

	private KindHead head(UUID project) {
		return heads.load().stream().filter((kind) -> kind.projectId().equals(project)).findFirst().orElseThrow();
	}

	private boolean isStored(KindHead head) {
		return rows("actor_history", head.generation()) > 0 && tileStore.builds().contains(head.build());
	}

	private long rows(String table, long generation) {
		return client.queryAll("SELECT count() AS row_count FROM " + table + " WHERE generation = " + generation).getFirst()
			.getLong("row_count");
	}

	private long rowsOf(UUID project) {
		return client.queryAll("SELECT count() AS row_count FROM merge(currentDatabase(), '^actor_(history|recent)$') "
			+ "WHERE project_id = {projectId:UUID}", Map.of("projectId", project.toString())).getFirst().getLong("row_count");
	}
}
