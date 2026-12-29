package cc.fascinated.prism.analytics.query.service.actor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.support.ActorFixtures;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ActorActivityAnswerTests extends ActorAnswerTestBase {

	private static final int RETENTION_DAYS = 90;
	private static final Instant HISTORY = Instant.parse("2026-09-12T00:00:00Z");
	private static final String SERVER = "0190a000-0000-7000-8000-000000000001";
	private static final String PROXY = "0190a000-0000-7000-8000-000000000002";
	private static final int MOST_VALUE_GROUPS = 50;

	private UUID projectId;

	@BeforeEach
	void seedProject() {
		projectId = seedKind();
	}

	@Test
	void rollingWindowsHoldAnActorForExactlySevenAndThirtyDays() {
		play("first", "2026-10-15T09:00:00Z");
		play("second", "2026-10-22T09:00:00Z");
		publish(projectId);

		Map<String, List<Double>> lines = lines(ask(daily("2026-10-15", "2026-11-22", "", "dau", "wau", "mau")));

		assertThat(daysWith(lines.get("dau"), 1)).containsExactly(0, 7);
		assertThat(daysWith(lines.get("wau"), 1)).as("the first actor leaves on the day the second one arrives")
			.containsExactlyElementsOf(IntStream.range(0, 14).boxed().toList());
		assertThat(daysWith(lines.get("mau"), 2)).containsExactlyElementsOf(IntStream.range(7, 30).boxed().toList());
		assertThat(daysWith(lines.get("mau"), 0)).containsExactly(37);

		Map<String, List<Double>> later = lines(ask(daily("2026-11-10", "2026-11-22", "", "mau")));
		assertThat(later.get("mau")).as("both actors were last seen before the window").containsExactly(2.0, 2.0, 2.0, 2.0,
			1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 0.0);
	}

	@Test
	void newAndReturningActorsAndEntriesSplitOnTheActorsFirstDay() {
		seedEntries();
		publish(projectId);

		Map<String, List<Double>> lines = lines(ask(daily("2026-11-01", "2026-11-03", "", "new_actors", "returning_actors",
			"new_entries", "returning_entries")));

		assertThat(lines).isEqualTo(Map.of("new_actors", List.of(2.0, 1.0), "returning_actors", List.of(0.0, 1.0),
			"new_entries", List.of(2.0, 0.0), "returning_entries", List.of(1.0, 1.0)));
	}

	@Test
	void regressionSegmentRestrictsTheEntryCounts() {
		seedEntries();
		store(projectId, "one", "player.death", "2026-11-01T12:00:00Z", "{}");
		publish(projectId);
		UUID segment = jdbcTemplate.queryForObject("""
			INSERT INTO saved_segments (project_id, name, kind, predicate, updated_at)
			VALUES (?, 'Died', 'actors', CAST(? AS jsonb), now())
			RETURNING id
			""", UUID.class, projectId, "{\"type\":\"event_count\",\"event_name\":\"player.death\",\"min\":1,"
			+ "\"from\":\"2026-11-01\",\"to\":\"2026-11-01\"}");

		Map<String, List<Double>> lines = lines(ask(daily("2026-11-01", "2026-11-03", ",\"segment\":\"" + segment + "\"",
			"new_entries", "returning_entries")));

		assertThat(lines).isEqualTo(Map.of("new_entries", List.of(1.0, 0.0), "returning_entries", List.of(1.0, 1.0)));
	}

	@Test
	void serverScopeAddsTheActorsAProxyRoutedToTheServer() {
		UUID otherProject = seedKind();
		for (UUID project : List.of(projectId, otherProject)) {
			store(project, "own", "player.join", "2026-11-01T09:00:00Z", server(SERVER));
			store(project, "elsewhere", "player.join", "2026-11-01T09:00:00Z", server(PROXY));
			store(project, "routed", "network.join", "2026-11-01T09:00:00Z",
				"{\"server\":\"" + PROXY + "\",\"to_server\":\"lobby\"}");
		}
		store(otherProject, "stranger", "player.join", "2026-11-01T09:00:00Z", server(SERVER));
		publish(projectId);
		publish(otherProject);
		String filter = ",\"filters\":[{\"property\":\"server\",\"op\":\"eq\",\"value\":\"" + SERVER + "\"}]";

		QueryResponse everywhere = ask(daily("2026-11-01", "2026-11-02", "", "dau"));
		QueryResponse filtered = ask(daily("2026-11-01", "2026-11-02", filter, "dau"));
		QueryResponse scoped = ask(daily("2026-11-01", "2026-11-02", ",\"server_scope\":\"" + SERVER + "\"", "dau"));

		assertSoftly((assertions) -> {
			assertions.assertThat(lines(everywhere).get("dau")).containsExactly(3.0);
			assertions.assertThat(lines(filtered).get("dau")).containsExactly(1.0);
			assertions.assertThat(lines(scoped).get("dau")).containsExactly(2.0);
		});
	}

	@Test
	void retentionCreditsOnlyTheExactDayAndChurnOnlyAWholeHorizonOfAbsence() {
		play("returns-on-day-seven", "2026-11-25T09:00:00Z", "2026-12-02T09:00:00Z");
		play("returns-around-day-seven", "2026-11-25T09:00:00Z", "2026-12-01T09:00:00Z", "2026-12-03T09:00:00Z");
		play("never-returns", "2026-11-25T09:00:00Z");
		play("too-recent", "2026-11-26T09:00:00Z", "2026-12-03T09:00:00Z");
		publish(projectId);

		Map<String, List<Double>> lines = lines(ask(cohorts("2026-11-25", "2026-11-27", ",\"interval\":\"1d\"",
			"cohort_size", "retained_actors", "retention", "churn")));

		assertThat(lines.get("cohort_size")).containsExactly(3.0, 1.0);
		assertThat(lines.get("retained_actors")).as("late events may still change the second cohort").containsExactly(1.0, null);
		assertThat(lines.get("retention")).containsExactly(1.0 / 3, null);
		assertThat(lines.get("churn")).containsExactly(1.0 / 3, null);
	}

	@Test
	void wholeRangeRetentionWeighsCohortsByTheirEntrants() {
		play("returns", "2026-11-20T09:00:00Z", "2026-11-27T09:00:00Z");
		for (String actorId : List.of("one", "two", "three", "four")) {
			play(actorId, "2026-11-22T09:00:00Z");
		}
		play("too-recent", "2026-11-27T09:00:00Z", "2026-12-04T09:00:00Z");
		publish(projectId);

		Map<String, Object> whole = onlyRow(ask(cohorts("2026-11-20", "2026-11-28", "", "cohort_size", "retained_actors",
			"retention")));

		assertThat(whole).isEqualTo(Map.of("horizon", "7", "cohort_size", 6.0, "retained_actors", 1.0, "retention", 0.2,
			"immature_cohorts", 2.0, "truncated_cohorts", 0.0));
	}

	@Test
	void regressionDaysAfterTheWatermarkAreNoImmatureCohorts() {
		play("today", "2026-12-10T09:00:00Z");
		publish(projectId);

		Map<String, Object> whole = onlyRow(ask(cohorts("2026-12-10", "2026-12-13", "", "cohort_size")));

		assertThat(whole).containsEntry("cohort_size", 1.0).containsEntry("immature_cohorts", 1.0);
	}

	@Test
	void returnsAreCreditedToTheEarliestTouchHoweverLateItArrives() {
		enter(projectId, "one", "2026-11-20T10:00:00Z", "second.example");
		enter(projectId, "one", "2026-11-20T09:00:00Z", "first.example");
		enter(projectId, "one", "2026-11-27T09:00:00Z", "third.example");
		enter(projectId, "two", "2026-11-20T09:00:00Z", "second.example");
		store(projectId, "unknown", "network.join", "2026-11-20T09:00:00Z", "{}");
		UUID otherProject = seedKind();
		enter(otherProject, "one", "2026-11-20T08:00:00Z", "other.example");
		publish(projectId);
		publish(otherProject);

		assertThat(cohortsByHost("retained_actors")).isEqualTo(Map.of("all", 1.0, "value first.example", 1.0,
			"value second.example", 0.0, "unknown", 0.0));
	}

	@Test
	void valuesBeyondTheFiftyLargestFoldIntoOtherButUnknownStaysVisible() {
		for (int index = 0; index <= MOST_VALUE_GROUPS; index++) {
			enter(projectId, "actor-" + index, "2026-11-20T09:00:00Z", "host-" + index + ".example");
		}
		store(projectId, "unknown", "network.join", "2026-11-20T09:00:00Z", "{}");
		publish(projectId);

		Map<String, Double> sizes = cohortsByHost("cohort_size");

		assertThat(sizes.keySet().stream().filter((group) -> group.startsWith("value "))).hasSize(MOST_VALUE_GROUPS);
		assertThat(sizes).containsEntry("other", 1.0).containsEntry("unknown", 1.0)
			.containsEntry("all", MOST_VALUE_GROUPS + 2.0);
	}

	private UUID seedKind() {
		return seedKind(RETENTION_DAYS, HISTORY);
	}

	private void seedEntries() {
		store(projectId, "one", "network.join", "2026-11-01T09:00:00Z", "{}");
		store(projectId, "one", "network.join", "2026-11-01T18:00:00Z", "{}");
		store(projectId, "one", "network.join", "2026-11-02T09:00:00Z", "{}");
		store(projectId, "two", "network.join", "2026-11-01T09:00:00Z", "{}");
		play("three", "2026-11-02T09:00:00Z");
	}

	private void play(String actorId, String... times) {
		for (String time : times) {
			store(projectId, actorId, "player.join", time, "{}");
		}
	}

	private void enter(UUID project, String actorId, String time, String host) {
		store(project, actorId, "network.join", time, "{\"join_host\":\"" + host + "\"}");
	}

	private void store(UUID project, String actorId, String event, String time, String properties) {
		long at = Instant.parse(time).toEpochMilli();
		ActorFixtures.insertEvent(client, project, KIND, event, actorId, at, at + 1_000, properties);
	}

	private Map<String, Double> cohortsByHost(String metric) {
		QueryResponse answer = ask(cohorts("2026-11-20", "2026-11-21", ",\"acquisition_dimension\":\"join_host\"", metric));
		return answer.rows().stream().map((row) -> named(answer, row))
			.collect(Collectors.toMap((row) -> row.get("acquisition_state").equals("value")
				? "value " + row.get("join_host") : (String) row.get("acquisition_state"), (row) -> (Double) row.get(metric)));
	}

	private QueryResponse ask(String fields) {
		return ask(projectId, KIND, List.of("lobby"), fields);
	}

	private static String daily(String from, String to, String more, String... metrics) {
		return request(from, to, ",\"interval\":\"1d\"" + more, metrics);
	}

	private static String cohorts(String from, String to, String more, String... metrics) {
		return request(from, to, ",\"horizon_days\":[7]" + more, metrics);
	}

	private static String request(String from, String to, String more, String... metrics) {
		return "{\"metrics\":[" + Arrays.stream(metrics)
			.map((metric) -> "{\"key\":\"" + metric + "\",\"aggregation\":\"" + metric + "\"}").collect(Collectors.joining(","))
			+ "],\"from\":\"" + from + "T00:00:00Z\",\"to\":\"" + to + "T00:00:00Z\"" + more + "}";
	}

	private static String server(String server) {
		return "{\"server\":\"" + server + "\"}";
	}

	private static List<Integer> daysWith(List<Double> values, double wanted) {
		return IntStream.range(0, values.size()).filter((index) -> values.get(index) == wanted).boxed().toList();
	}
}
