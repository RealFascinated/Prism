package cc.fascinated.prism.analytics.query.service.actor;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorRules.ActivityWindow;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorFixtures.GroupEvent;
import cc.fascinated.prism.support.ActorKindFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Tests what a kind answers while the engine follows its events and its rules, for the cases a random history does not
 * reach.
 */
class ActorEngineAnswerTests extends ActorAnswerTestBase {

	private static final int RETENTION_DAYS = 30;
	private static final Instant JOINED = Instant.parse("2026-12-10T10:00:00Z");

	@Autowired
	private ActorKindRepository actorKindRepository;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Test
	void regressionAHeartbeatAfterTheIdleTimeoutResumesTheSession() {
		UUID project = seedProject("minecraft", minecraftRules());
		engine().setTime(JOINED);
		publish(project);
		store(project, event("network.join", 0));
		engine().passAt(JOINED.plusSeconds(300));

		store(project, event("network.heartbeat", 600), event("network.quit", 720));
		engine().settleFrom(JOINED.plusSeconds(900));

		assertThat(sessions(project, KIND)).containsExactly(1.0, 720_000.0);
	}

	@Test
	void sessionsAddedToAKindCoverEventsFromBeforeTheEdit() {
		ActorRules rules = minecraftRules();
		ActorRules withoutSessions = mapper.readValue(mapper.writeValueAsString(rules)
			.replaceFirst("\"mode\":\"LIFECYCLE\"", "\"mode\":\"NONE\""), ActorRules.class);
		UUID project = seedProject("minecraft", withoutSessions);
		store(project, event("network.join", 0), event("network.quit", 720));
		publish(project);

		stage(project, 1, rules);
		engine().settle();

		assertThat(sessions(project, KIND)).containsExactly(1.0, 720_000.0);
	}

	@Test
	void anEventWithPropertiesOfTheWrongTypeDoesNotStopItsProject() {
		UUID project = seedProject("minecraft", minecraftRules());
		publish(project);
		store(project, event("network.join", 0), event("network.quit", 720),
			new GroupEvent("player.join", "odd", at(0), at(0), "{\"server\":[1,{\"a\":2}],\"rejoin_grace_ms\":\"soon\"}"),
			new GroupEvent("player.heartbeat", "odd", at(30), at(30),
				"{\"server\":7,\"active_ms\":\"many\",\"window_ms\":-30000}"),
			new GroupEvent("player.heartbeat", "odd", at(60), at(60),
				"{\"server\":null,\"active_ms\":-1e300,\"window_ms\":1e300}"));

		engine().settleFrom(WATERMARK);

		assertThat(onlyRow(ask(project, KIND, List.of(), "{\"metrics\":[{\"key\":\"starters\",\"aggregation\":\"starters\"}],"
			+ window() + "}")).get("starters")).isEqualTo(2.0);
	}

	@Test
	void regressionAKindWithUnreadableRulesDoesNotStopOtherProjects() {
		UUID broken = seedProject("minecraft", minecraftRules());
		UUID healthy = seedProject("minecraft", minecraftRules());
		publish(broken);
		publish(healthy);
		jdbcTemplate.update("UPDATE actor_kinds SET rules = '{}', revision = revision + 1 WHERE project_id = ?", broken);
		store(broken, event("network.join", 0));
		store(healthy, event("network.join", 0), event("network.quit", 720));

		engine().passAt(WATERMARK.plusSeconds(1));
		engine().passAt(WATERMARK.plusSeconds(120));

		assertThat(sessions(healthy, KIND)).containsExactly(1.0, 720_000.0);
	}

	@Test
	void aProjectBeingDeletedIsNotBuilt() {
		UUID deleted = seedProject("minecraft", minecraftRules());
		jdbcTemplate.update("UPDATE projects SET deletion_requested_at = now() WHERE id = ?", deleted);
		engine().follow(deleted);

		engine().passAt(WATERMARK);

		assertThat(jdbcTemplate.queryForObject("SELECT build FROM actor_kinds WHERE project_id = ?", Long.class, deleted))
			.isZero();
	}

	@Test
	void aKindOfVisitorsIsBuiltInAMinecraftProject() {
		ActorRules visitors = packs.require("generic").presets().get("web");
		UUID project = seedProject("minecraft", visitors);
		ActorFixtures.insertGroup(jdbcTemplate, client, project, visitors.kind(),
			List.of(event("page_view", 0), event("page_view", 600)));

		publish(project);

		assertThat(sessions(project, visitors.kind())).containsExactly(1.0, 600_000.0);
	}

	/**
	 * Reads right after the last event, when a session whose quit was not recognised would still be open and so have no
	 * length.
	 */
	@ParameterizedTest
	@MethodSource
	void regressionAMinecraftPlayerIsOfflineOnceTheLastServerSaysSo(String story, List<GroupEvent> events, double visits,
		double averageMs) {
		UUID project = seedProject("minecraft", minecraftRules());
		publish(project);
		store(project, events.toArray(GroupEvent[]::new));

		engine().settleFrom(Instant.ofEpochMilli(events.getLast().timestampMs()).plusSeconds(1));

		assertThat(sessions(project, KIND)).containsExactly(visits, averageMs);
	}

	private static Stream<Arguments> regressionAMinecraftPlayerIsOfflineOnceTheLastServerSaysSo() {
		return Stream.of(
			Arguments.of("a proxy reports a switch and the quit",
				List.of(event("network.join", 100, "{\"server\":\"proxy\",\"to_server\":\"lobby\"}"),
					event("network.switch", 200, "{\"server\":\"proxy\",\"from_server\":\"lobby\",\"to_server\":\"survival\"}"),
					event("network.quit", 300, "{\"server\":\"proxy\",\"from_server\":\"survival\"}")), 1.0, 200_000.0),
			Arguments.of("two servers without a proxy overlap and the first one is left first",
				List.of(event("player.join", 100, "{\"server\":\"first\"}"), event("player.join", 200, "{\"server\":\"second\"}"),
					event("player.quit", 300, "{\"server\":\"first\"}"), event("player.quit", 400, "{\"server\":\"second\"}")),
				2.0, 150_000.0),
			Arguments.of("a server without a proxy sends a lone network join",
				List.of(event("network.join", 0, "{\"server\":\"lobby\",\"layer\":\"direct\"}"),
					event("player.join", 0, "{\"server\":\"lobby\"}"), event("player.quit", 60, "{\"server\":\"lobby\"}")),
				1.0, 60_000.0));
	}

	/**
	 * Every property the rules name has to be part of what the engine reads: the world and the grace decide how many visits
	 * there are, and of two joins in one millisecond the same one has to win whichever is stored first.
	 */
	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void everyPropertyTheRulesNameShapesTheSessionsInEitherInsertOrder(boolean reversed) {
		ActorRules rules = new ActorRules(1, "actor", "Actor", Set.of(), new Identity("actor_id", ValueFormat.TEXT), Map.of(),
			"world", Mode.LIFECYCLE, List.of(new ActorRules.Stream("backend", false, List.of("backend"), "player.join",
				"player.heartbeat", "player.quit", null, 60, new StreamKeys("world", null, 64, "grace_ms", 300_000L,
					new ActivityWindow("active", "measured", 60_000L)))), null, List.of(), List.of(), null);
		UUID project = seedProject("generic", rules);
		List<GroupEvent> events = new ArrayList<>(List.of(
			event("player.join", 0, "{\"world\":\"w1\"}"),
			event("player.join", 0, "{\"world\":\"w0\"}"),
			event("player.heartbeat", 30, "{\"world\":\"w1\",\"active\":10000,\"measured\":30000}"),
			event("player.quit", 40, "{\"world\":\"w1\"}"),
			event("player.join", 50, "{\"world\":\"w1\",\"grace_ms\":15000}"),
			event("player.quit", 60, "{\"world\":\"w1\"}"),
			event("player.join", 60, "{\"world\":\"w2\"}"),
			event("player.quit", 90, "{\"world\":\"w2\"}")));
		if (reversed) {
			Collections.reverse(events);
		}
		events.forEach((event) -> ActorFixtures.insertGroup(jdbcTemplate, client, project, rules.kind(), List.of(event)));

		publish(project);

		assertThat(sessions(project, rules.kind())).containsExactly(2.0, 40_000.0);
		assertThat(lines(ask(project, rules.kind(), List.of(), "{\"interval\":\"1d\",\"metrics\":["
			+ "{\"key\":\"active\",\"aggregation\":\"active_ms\"}]," + window() + "}")))
			.isEqualTo(Map.of("active", List.of(10_000.0)));
	}

	private ActorRules minecraftRules() {
		return packs.require("minecraft").presets().get("minecraft");
	}

	private UUID seedProject(String type, ActorRules rules) {
		return ActorKindFixtures.seedRulesProject(jdbcTemplate, mapper, type, rules, RETENTION_DAYS, null);
	}

	private void stage(UUID project, long revision, ActorRules rules) {
		new TransactionTemplate(transactionManager).executeWithoutResult((status) -> assertThat(
			actorKindRepository.stagePendingRules(project, rules.kind(), revision, mapper.writeValueAsString(rules)))
			.isEqualTo(1));
	}

	private void store(UUID project, GroupEvent... events) {
		ActorFixtures.insertGroup(jdbcTemplate, client, project, KIND, Arrays.asList(events));
	}

	private static GroupEvent event(String name, long secondsAfterJoin) {
		return event(name, secondsAfterJoin, "{}");
	}

	private static GroupEvent event(String name, long secondsAfterJoin, String properties) {
		return new GroupEvent(name, "actor", at(secondsAfterJoin), at(secondsAfterJoin), properties);
	}

	private static long at(long secondsAfterJoin) {
		return JOINED.plusSeconds(secondsAfterJoin).toEpochMilli();
	}

	private static String window() {
		return "\"from\":\"2026-12-10T00:00:00Z\",\"to\":\"2026-12-11T00:00:00Z\"";
	}

	/**
	 * Reads how many sessions the day has and how long they are on average.
	 */
	private List<Object> sessions(UUID project, String kind) {
		Map<String, Object> row = onlyRow(ask(project, kind, List.of(), "{\"metrics\":["
			+ "{\"key\":\"sessions\",\"aggregation\":\"sessions\"},"
			+ "{\"key\":\"avg_session_ms\",\"aggregation\":\"avg_session_ms\"}]," + window() + "}"));
		return List.of(row.get("sessions"), row.get("avg_session_ms"));
	}
}
