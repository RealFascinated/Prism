package cc.fascinated.prism.analytics.query.controller;

import static cc.fascinated.prism.support.TestJson.values;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.UsageFixtures;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;

/**
 * {@code previous_period} answers the period before the range with the same statement. Every case compares the
 * {@code previous} block with what a second request for exactly that period answers.
 */
class PreviousPeriodQueryTests extends IntegrationTestBase {

	private static final Instant FROM = Instant.now().truncatedTo(ChronoUnit.DAYS).minus(3, ChronoUnit.DAYS).plus(12, ChronoUnit.HOURS);
	private static final Instant TO = FROM.plus(3, ChronoUnit.HOURS);
	private static final Instant PREVIOUS_FROM = FROM.minus(3, ChronoUnit.HOURS);
	private static final LocalDate DAY = LocalDate.now(ZoneOffset.UTC).minusDays(20);

	private Account owner;
	private UUID projectId;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
		projectId = ProjectFixtures.createProject(owner, accounts().createOrg(owner), "web");
		EventFixtures.ingest(port, jdbcTemplate, projectId,
			event(PREVIOUS_FROM.plusSeconds(5400), 3.0, "a1"), event(PREVIOUS_FROM.plusSeconds(9000), 9.0, "a2"),
			event(FROM.plusSeconds(600), 10.0, "a1"), event(FROM.plusSeconds(4000), 20.0, "a2"),
			event(FROM.plusSeconds(4100), 30.0, "a1"));
		UsageFixtures.projectUsage(jdbcTemplate, projectId, DAY.plusDays(1), 100, 1000, 10, 1);
		UsageFixtures.projectUsage(jdbcTemplate, projectId, DAY.plusDays(3), 50, 500, 5, 0);
		UsageFixtures.projectUsage(jdbcTemplate, projectId, DAY.plusDays(6), 7, 70, 2, 0);
	}

	private static String event(Instant timestamp, double value, String actor) {
		return "{\"event_name\":\"pp\",\"timestamp\":\"" + timestamp + "\",\"value\":" + value
			+ ",\"actor_kind\":\"actor\",\"actor_id\":\"" + actor + "\",\"properties\":{}}";
	}

	private Reply post(String source, String shape, Instant from, Instant to, boolean previous) throws Exception {
		return owner.client().post("/api/v1/projects/" + projectId + "/query", "{" + source + shape + ",\"from\":\"" + from
			+ "\",\"to\":\"" + to + "\"" + (previous ? ",\"previous_period\":true" : "") + "}");
	}

	private JsonNode ok(Reply reply) {
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body();
	}

	private void assertSeriesMatchTwoStatements(String source, String shape, Instant from, Instant to) throws Exception {
		JsonNode combined = ok(post(source, shape, from, to, true));
		long length = to.getEpochSecond() - from.getEpochSecond();
		JsonNode current = ok(post(source, shape, from, to, false));
		JsonNode before = ok(post(source, shape, from.minusSeconds(length), from, false));

		assertThat(combined.get("series").toString()).isEqualTo(current.get("series").toString());
		assertThat(combined.get("timestamps")).isEqualTo(current.get("timestamps"));
		JsonNode previous = combined.get("previous");
		assertThat(previous.get("series").toString()).isEqualTo(before.get("series").toString());
		assertThat(previous.get("timestamps")).isEqualTo(before.get("timestamps"));
		assertThat(Instant.parse(previous.get("to").asString())).isEqualTo(Instant.parse(before.get("to").asString()));
	}

	@ParameterizedTest
	@ValueSource(strings = {"count", "sum", "avg", "min", "p50", "unique_actors", "latest"})
	void eventSeriesAnswerBothPeriodsLikeTwoStatements(String aggregation) throws Exception {
		assertSeriesMatchTwoStatements("\"event_name\":\"pp\",", "\"aggregation\":\"" + aggregation + "\",\"interval\":\"1h\"",
			FROM, TO);
	}

	@Test
	void aBucketSharedByBothPeriodsCountsForEachOfThem() throws Exception {
		assertSeriesMatchTwoStatements("\"event_name\":\"pp\",", "\"aggregation\":\"count\",\"interval\":\"1d\"", FROM, TO);
	}

	@Test
	void multiMetricSeriesAnswerBothPeriodsLikeTwoStatements() throws Exception {
		assertSeriesMatchTwoStatements("\"event_name\":\"pp\",", "\"interval\":\"1h\",\"metrics\":["
			+ "{\"key\":\"n\",\"aggregation\":\"count\"},{\"key\":\"typical\",\"aggregation\":\"p50\"},"
			+ "{\"key\":\"high\",\"aggregation\":\"p99\"}]", FROM, TO);
	}

	@Test
	void aPeriodWithoutEventsIsAnEmptyPeriodNotAMissingOne() throws Exception {
		Instant quiet = FROM.minus(10, ChronoUnit.DAYS);
		JsonNode response = ok(post("\"event_name\":\"pp\",", "\"aggregation\":\"count\",\"interval\":\"1h\"", quiet,
			quiet.plus(3, ChronoUnit.HOURS), true));
		assertThat(values(response.get("previous").get("series").get(0))).containsExactly(0.0, 0.0, 0.0);
	}

	@ParameterizedTest
	@ValueSource(strings = {"count", "avg", "p50", "unique_actors", "first_seen", "rate"})
	void eventTablesAnswerBothPeriodsLikeTwoStatements(String aggregation) throws Exception {
		String shape = "\"metrics\":[{\"key\":\"v\",\"aggregation\":\"" + aggregation + "\""
			+ (aggregation.equals("rate") ? ",\"per\":\"1h\"" : "") + "}]";
		JsonNode combined = ok(post("\"event_name\":\"pp\",", shape, FROM, TO, true));
		JsonNode current = ok(post("\"event_name\":\"pp\",", shape, FROM, TO, false));
		JsonNode before = ok(post("\"event_name\":\"pp\",", shape, PREVIOUS_FROM, FROM, false));

		assertThat(combined.get("rows")).isEqualTo(current.get("rows"));
		assertThat(combined.get("previous").get("rows")).isEqualTo(before.get("rows"));
	}

	@Test
	void usageSeriesAndTablesAnswerBothPeriodsLikeTwoStatements() throws Exception {
		Instant from = DAY.plusDays(4).atStartOfDay().toInstant(ZoneOffset.UTC);
		Instant to = DAY.plusDays(8).atStartOfDay().toInstant(ZoneOffset.UTC);
		assertSeriesMatchTwoStatements("\"source\":\"usage\",", "\"aggregation\":\"sum\",\"property\":\"events\"", from, to);

		String shape = "\"metrics\":[{\"key\":\"events\",\"aggregation\":\"sum\",\"property\":\"events\"}]";
		JsonNode combined = ok(post("\"source\":\"usage\",", shape, from, to, true));
		JsonNode before = ok(post("\"source\":\"usage\",", shape, DAY.plusDays(0).atStartOfDay().toInstant(ZoneOffset.UTC), from, false));
		assertThat(combined.get("rows").toString()).isEqualTo("[[7.0]]");
		assertThat(combined.get("previous").get("rows")).isEqualTo(before.get("rows"));
		assertThat(combined.get("previous").get("rows").toString()).isEqualTo("[[150.0]]");
	}

	@Test
	void withoutPreviousPeriodThereIsNoPreviousBlock() throws Exception {
		assertThat(ok(post("\"event_name\":\"pp\",", "\"aggregation\":\"count\",\"interval\":\"1h\"", FROM, TO, false))
			.has("previous")).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = {
		"\"aggregation\":\"count\",\"interval\":\"1h\",\"group_by\":[\"region\"]",
		"\"metrics\":[{\"key\":\"v\",\"aggregation\":\"share_of_cohort\"}]",
		"\"aggregation\":\"count\",\"interval\":\"1h\",\"cohort\":{\"event_name\":\"pp\"}"})
	void previousPeriodIsRejectedWhereTheTwoPeriodsWouldNotMatch(String shape) throws Exception {
		Reply reply = post("\"event_name\":\"pp\",", shape, FROM, TO, true);
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(400);
		assertThat(reply.body().get("code").asString()).isEqualTo("invalid_query");
	}

	@Test
	void previousPeriodIsRejectedForActors() throws Exception {
		Reply reply = post("\"source\":\"actors\",", "\"aggregation\":\"count\"", FROM, TO, true);
		assertThat(reply.status()).isEqualTo(400);
		assertThat(List.of("invalid_query")).contains(reply.body().get("code").asString());
	}
}
