package cc.fascinated.prism.analytics.query.service.actor;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.ActorKindFixtures;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ActorSessionAnswerTests extends ActorAnswerTestBase {

	private static final int RETENTION_DAYS = 30;
	private static final Instant HISTORY = Instant.parse("2026-11-11T00:00:00Z");
	private static final String SERVER = "0190a000-0000-7000-8000-000000000001";
	private static final String OTHER_SERVER = "0190a000-0000-7000-8000-000000000002";
	private static final double MINUTE = 60_000.0;
	private static final String TOTALS = "\"metrics\":[{\"key\":\"sessions\",\"aggregation\":\"sessions\"},"
		+ "{\"key\":\"starters\",\"aggregation\":\"starters\"},"
		+ "{\"key\":\"median\",\"aggregation\":\"median_session_ms\"}]";

	private UUID projectId;

	@BeforeEach
	void seedProject() {
		projectId = seedKind(RETENTION_DAYS, HISTORY);
	}

	@Test
	void openEndsHaveNoLengthAndUnseenStartsAreNotCounted() {
		visit("one", SERVER, "2026-12-10T01:00:00Z", "2026-12-10T01:00:00.004Z");
		visit("two", SERVER, "2026-12-10T02:00:00Z", "2026-12-10T02:00:00.002Z");
		visit("may-reconnect", SERVER, "2026-12-10T11:58:00Z", "2026-12-10T11:59:30Z");
		store("joined-unseen", "player.heartbeat", "2026-12-10T05:00:00Z", server(SERVER));
		store("joined-unseen", "player.quit", "2026-12-10T05:01:00Z", server(SERVER));
		publish(projectId);

		QueryResponse answer = ask(TOTALS, "2026-12-10", "2026-12-11");

		assertThat(onlyRow(answer)).isEqualTo(Map.of("sessions", 3.0, "starters", 3.0, "median", 3.0));
		assertThat(answer.coverage().incompleteSessions()).isEqualTo(1);
		assertThat(answer.coverage().censoredSessions()).isEqualTo(1);
	}

	@Test
	void aServerFilterCountsOnlyThatServersPartOfAVisit() {
		store("one", "player.join", "2026-12-05T10:00:00Z", server(SERVER));
		store("one", "player.quit", "2026-12-05T10:01:00Z", server(SERVER));
		store("one", "player.join", "2026-12-05T10:01:00Z", server(OTHER_SERVER));
		store("one", "player.quit", "2026-12-05T10:03:00Z", server(OTHER_SERVER));
		visit("one", OTHER_SERVER, "2026-12-05T12:00:00Z", "2026-12-05T12:02:00Z");
		publish(projectId);

		Map<String, Object> everywhere = onlyRow(ask(TOTALS, "2026-12-05", "2026-12-06"));
		Map<String, Object> server = onlyRow(ask(TOTALS + ",\"filters\":[{\"property\":\"server\",\"op\":\"eq\",\"value\":\""
			+ SERVER + "\"}]", "2026-12-05", "2026-12-06"));

		assertThat(everywhere).isEqualTo(Map.of("sessions", 3.0, "starters", 1.0, "median", 2 * MINUTE));
		assertThat(server).isEqualTo(Map.of("sessions", 1.0, "starters", 1.0, "median", MINUTE));
	}

	@ParameterizedTest
	@CsvSource({"10:02, 1", "10:01, 2"})
	void peakCountsOnlyVisitsThatOverlap(String secondStart, double peak) {
		visit("one", SERVER, "2026-12-05T10:00:00Z", "2026-12-05T10:02:00Z");
		visit("two", SERVER, "2026-12-05T" + secondStart + ":00Z", "2026-12-05T10:03:00Z");
		publish(projectId);

		assertThat(lines(ask(lifecycle("pcu"), "2026-12-05", "2026-12-06")).get("pcu")).containsExactly(peak);
	}

	@Test
	void aVisitAcrossMidnightIsSplitAndOneEndingThereBelongsToTheFirstDay() {
		visit("across", SERVER, "2026-12-05T23:59:00Z", "2026-12-06T00:01:00Z");
		visit("until", SERVER, "2026-12-05T23:59:00Z", "2026-12-06T00:00:00Z");
		publish(projectId);

		Map<String, List<Double>> bothDays = lines(ask(lifecycle("connected_ms", "ccu", "pcu"), "2026-12-05", "2026-12-07"));
		Map<String, List<Double>> secondDay = lines(ask(lifecycle("connected_ms", "ccu", "pcu"), "2026-12-06", "2026-12-07"));

		assertThat(bothDays).isEqualTo(Map.of("connected_ms", List.of(2 * MINUTE, MINUTE), "ccu", List.of(0.0, 1.0),
			"pcu", List.of(2.0, 1.0)));
		assertThat(secondDay).as("the visit began before the window")
			.isEqualTo(Map.of("connected_ms", List.of(MINUTE), "ccu", List.of(1.0), "pcu", List.of(1.0)));
	}

	@Test
	void activeTimeIsUnavailableOnADayWithoutAnActivityReport() {
		store("one", "player.join", "2026-12-05T10:00:00Z", server(SERVER));
		store("one", "player.heartbeat", "2026-12-05T10:01:00Z",
			"{\"server\":\"" + SERVER + "\",\"active_ms\":20000,\"window_ms\":60000}");
		store("one", "player.quit", "2026-12-05T10:02:00Z", server(SERVER));
		store("one", "network.join", "2026-12-06T10:00:00Z", "{}");
		store("one", "network.quit", "2026-12-06T10:01:00Z", "{}");
		publish(projectId);

		assertThat(lines(ask(lifecycle("active_ms"), "2026-12-05", "2026-12-07")).get("active_ms"))
			.containsExactly(20_000.0, null);
	}

	@Test
	void aStreamFilterCountsOnlyTheVisitsThatStreamReported() {
		visit("backend-only", SERVER, "2026-12-05T10:00:00Z", "2026-12-05T10:01:00Z");
		store("network-only", "network.join", "2026-12-05T10:00:00Z", "{}");
		store("network-only", "network.quit", "2026-12-05T10:02:00Z", "{}");
		publish(projectId);

		assertThat(onlyRow(ask(TOTALS + ",\"stream\":\"backend\"", "2026-12-05", "2026-12-06"))).containsEntry("median", MINUTE);
		assertThat(onlyRow(ask(TOTALS + ",\"stream\":\"network\"", "2026-12-05", "2026-12-06")))
			.containsEntry("median", 2 * MINUTE);
		assertThat(lines(ask(lifecycle("connected_ms") + ",\"stream\":\"network\"", "2026-12-05", "2026-12-06")))
			.containsEntry("connected_ms", List.of(2 * MINUTE));
	}

	@Test
	void regressionAWebVisitLastsFromItsFirstToItsLastEvent() {
		UUID website = ActorKindFixtures.seedPresetProject(jdbcTemplate, mapper, packs, "generic", "web",
			RETENTION_DAYS, HISTORY);
		for (String time : List.of("2026-12-05T10:00:00Z", "2026-12-05T10:05:00Z")) {
			long at = Instant.parse(time).toEpochMilli();
			ActorFixtures.insertEvent(client, website, "visitor", "page_view", "one", at, at, "{}");
		}
		publish(website);

		Map<String, Object> totals = onlyRow(ask(website, "visitor", List.of(), "{" + TOTALS
			+ ",\"from\":\"2026-12-05T00:00:00Z\",\"to\":\"2026-12-06T00:00:00Z\"}"));

		assertThat(totals).isEqualTo(Map.of("sessions", 1.0, "starters", 1.0, "median", 5 * MINUTE));
	}

	private void visit(String actorId, String server, String from, String until) {
		store(actorId, "player.join", from, server(server));
		store(actorId, "player.quit", until, server(server));
	}

	private void store(String actorId, String event, String time, String properties) {
		long at = Instant.parse(time).toEpochMilli();
		ActorFixtures.insertEvent(client, projectId, KIND, event, actorId, at, at, properties);
	}

	private QueryResponse ask(String fields, String from, String to) {
		return ask(projectId, KIND, List.of(), "{" + fields + ",\"from\":\"" + from + "T00:00:00Z\",\"to\":\"" + to
			+ "T00:00:00Z\"}");
	}

	private static String lifecycle(String... metrics) {
		return "\"interval\":\"1d\",\"metrics\":[" + Arrays.stream(metrics)
			.map((metric) -> "{\"key\":\"" + metric + "\",\"aggregation\":\"" + metric + "\"}").collect(Collectors.joining(","))
			+ "]";
	}

	private static String server(String server) {
		return "{\"server\":\"" + server + "\"}";
	}
}
