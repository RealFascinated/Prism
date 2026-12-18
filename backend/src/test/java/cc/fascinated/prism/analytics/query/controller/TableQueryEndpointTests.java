package cc.fascinated.prism.analytics.query.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * Table queries against real events. The fixture: seven actors with a {@code first-action} event (dig: a1 a2 a4 a7,
 * craft: a3 a6, chat: a5, playtimes 60000, 120000, 180000 for the diggers a1 a2 a7), and {@code player-quit} events
 * for a1 a2 a3 a6 a7 with one lifetime session on a survival server, a4 on a creative server and a5 with two sessions,
 * so the cohort (one session, survival) is a1 a2 a3 a6 a7.
 */
class TableQueryEndpointTests extends IntegrationTestBase {

	private static final Instant H0 = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(5, ChronoUnit.HOURS);
	private static final String COHORT = "\"cohort\":{\"event_name\":\"player-quit\",\"filters\":["
		+ "{\"property\":\"lifetime_sessions\",\"op\":\"eq\",\"value\":1},"
		+ "{\"property\":\"server_type\",\"op\":\"eq\",\"value\":\"SURVIVAL\"}]}";

	@Autowired
	private Client clickHouse;

	private Account owner;
	private UUID projectId;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		projectId = ProjectFixtures.createProject(owner, orgId, "web");
		EventFixtures.ingest(port, jdbcTemplate, projectId,
			first("a1", "dig", 60000), first("a2", "dig", 120000), first("a3", "craft", 30000),
			first("a4", "dig", 10000), first("a5", "chat", 5000), first("a6", "craft", 90000),
			first("a7", "dig", 180000),
			quit("a1", 1, "SURVIVAL"), quit("a2", 1, "SURVIVAL"), quit("a3", 1, "SURVIVAL"), quit("a4", 1, "CREATIVE"),
			quit("a5", 2, "SURVIVAL"), quit("a6", 1, "SURVIVAL"), quit("a7", 1, "SURVIVAL"));
	}

	@Test
	void regressionEventTableKeepsItsFractionalHalfOpenBounds() throws Exception {
		long second = Instant.parse("2026-12-01T12:00:00Z").toEpochMilli();
		for (long offset : List.of(249L, 250L, 749L, 750L)) {
			long timestamp = second + offset;
			ActorFixtures.insertEvent(clickHouse, projectId, "actor", "fractional_bounds", "a1", timestamp, timestamp, "{}");
		}
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query", """
			{"event_name":"fractional_bounds","metrics":[{"key":"events","aggregation":"count"}],
			"from":"2026-12-01T12:00:00.250Z","to":"2026-12-01T12:00:00.750Z"}
			""");

		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		assertThat(reply.body().get("rows").get(0).get(0).asDouble()).isEqualTo(2);
	}

	private static String first(String actor, String action, int playtime) {
		return "{\"event_name\":\"first-action\",\"timestamp\":\"" + H0.plusSeconds(600) + "\",\"actor_kind\":\"actor\",\"actor_id\":\"" + actor
			+ "\",\"properties\":{\"action\":\"" + action + "\",\"playtime_active_ms\":" + playtime + "}}";
	}

	private static String quit(String actor, int sessions, String serverType) {
		return "{\"event_name\":\"player-quit\",\"timestamp\":\"" + H0.plusSeconds(1200) + "\",\"actor_kind\":\"actor\",\"actor_id\":\"" + actor
			+ "\",\"properties\":{\"lifetime_sessions\":" + sessions + ",\"server_type\":\"" + serverType + "\"}}";
	}

	private String body(String extra) {
		return "{\"event_name\":\"first-action\",\"group_by\":[\"action\"],\"from\":\"" + H0 + "\",\"to\":\""
			+ H0.plus(3, ChronoUnit.HOURS) + "\"," + extra + "}";
	}

	private JsonNode run(String extra) throws Exception {
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query", body(extra));
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body();
	}

	private static final String METRICS = "\"metrics\":[{\"key\":\"players\",\"aggregation\":\"unique_actors\"},"
		+ "{\"key\":\"reached\",\"aggregation\":\"share_of_cohort\"},"
		+ "{\"key\":\"median\",\"aggregation\":\"p50\",\"property\":\"playtime_active_ms\"}]";

	@Test
	void ownersExampleSharesAndOrdersWithinTheCohort() throws Exception {
		JsonNode response = run(METRICS + ",\"order_by\":{\"by\":\"players\",\"direction\":\"desc\"},\"limit\":15," + COHORT);

		JsonNode rows = response.get("rows");
		assertThat(rows.size()).isEqualTo(2);
		assertThat(rows.get(0).get(0).asString()).isEqualTo("dig");
		assertThat(rows.get(0).get(1).asDouble()).isEqualTo(3.0);
		assertThat(rows.get(0).get(2).asDouble()).isCloseTo(60.0, within(0.0001));
		assertThat(rows.get(0).get(3).asDouble()).isEqualTo(120000.0);
		assertThat(rows.get(1).get(0).asString()).isEqualTo("craft");
		assertThat(rows.get(1).get(1).asDouble()).isEqualTo(2.0);
		assertThat(rows.get(1).get(2).asDouble()).isCloseTo(40.0, within(0.0001));
		assertThat(rows.get(1).get(3).asDouble()).isBetween(30000.0, 90000.0);
	}

	@Test
	void withoutACohortTheShareIsOfAllActorsInRange() throws Exception {
		JsonNode response = run("\"metrics\":[{\"key\":\"players\",\"aggregation\":\"unique_actors\"},"
			+ "{\"key\":\"reached\",\"aggregation\":\"share_of_cohort\"}]");
		JsonNode rows = response.get("rows");
		assertThat(rows.size()).isEqualTo(3);
		assertThat(rows.get(0).get(0).asString()).isEqualTo("dig");
		assertThat(rows.get(0).get(1).asDouble()).isEqualTo(4.0);
		assertThat(rows.get(0).get(2).asDouble()).isCloseTo(100.0 * 4 / 7, within(0.0001));
	}

	@Test
	void ordersByAMetricAscendingAndTruncatesToTheLimit() throws Exception {
		JsonNode response = run(METRICS + ",\"order_by\":{\"by\":\"reached\",\"direction\":\"asc\"},\"limit\":1");
		assertThat(response.get("rows").size()).isEqualTo(1);
		assertThat(response.get("rows").get(0).get(0).asString()).isEqualTo("chat");
		assertThat(response.get("total_rows").asLong()).isEqualTo(3);
		assertThat(response.get("truncated").asBoolean()).isTrue();
	}

	@Test
	void regressionTableRateDividesByTheExactFractionalRange() throws Exception {
		long second = Instant.parse("2026-12-01T12:00:00Z").toEpochMilli();
		for (long offset : List.of(500L, 1000L, 1500L, 2000L)) {
			ActorFixtures.insertEvent(clickHouse, projectId, "actor", "fractional_rate", "a1", second + offset,
				second + offset, "{}");
		}
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query", """
			{"event_name":"fractional_rate","metrics":[{"key":"rate","aggregation":"rate","per":"1s"}],
			"from":"2026-12-01T12:00:00.500Z","to":"2026-12-01T12:00:02.500Z"}
			""");

		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		assertThat(reply.body().get("rows").get(0).get(0).asDouble()).isEqualTo(2.0);
	}
}
