package cc.fascinated.prism.analytics.query.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static cc.fascinated.prism.support.TestJson.values;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Queries against real events that went in through the ingest endpoint. The fixture, from a whole hour {@code h0}:
 * <pre>
 * hour 0: purchase 10 (actor a1, eu, pro, items 2), purchase 20 (a2, us, free, items 4), login
 * hour 1: purchase 30 (a1, eu, pro, items 6), purchase without value (a3, eu)
 * hour 2: purchase 40 (no actor, region "Eu-West")
 * </pre>
 */
class QueryEndpointTests extends IntegrationTestBase {

	/**
	 * Start of the seeded window: noon of yesterday in UTC. The window spans three hours, so it never crosses a UTC
	 * midnight and a one-day interval always yields a single bucket, whatever time of day the test runs.
	 */
	private static final Instant H0 = Instant.now().truncatedTo(ChronoUnit.DAYS).minus(1, ChronoUnit.DAYS).plus(12, ChronoUnit.HOURS);


	private Account owner;
	private UUID orgId;
	private UUID projectId;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
		orgId = accounts().createOrg(owner);
		projectId = ProjectFixtures.createProject(owner, orgId, "web");
		ingest(projectId,
			event("purchase", H0.plusSeconds(300), 10.0, "a1", "\"region\":\"eu\",\"plan\":\"pro\",\"items\":2"),
			event("purchase", H0.plusSeconds(2100), 20.0, "a2", "\"region\":\"us\",\"plan\":\"free\",\"items\":4"),
			event("login", H0.plusSeconds(600), null, "a1", "\"region\":\"eu\""),
			event("purchase", H0.plusSeconds(4200), 30.0, "a1", "\"region\":\"eu\",\"plan\":\"pro\",\"items\":6"),
			event("purchase", H0.plusSeconds(4800), null, "a3", "\"region\":\"eu\""),
			event("purchase", H0.plusSeconds(7500), 40.0, null, "\"region\":\"Eu-West\""));
	}

	private static String event(String name, Instant timestamp, Double value, String actor, String properties) {
		return event(name, timestamp, value, actor, properties, "actor");
	}

	private static String event(String name, Instant timestamp, Double value, String actor, String properties, String kind) {
		return "{\"event_name\":\"" + name + "\",\"timestamp\":\"" + timestamp + "\""
			+ (value == null ? "" : ",\"value\":" + value) + (actor == null ? "" : ",\"actor_kind\":\"" + kind + "\",\"actor_id\":\"" + actor + "\"")
			+ ",\"properties\":{" + properties + "}}";
	}

	/** Enables the visitor kind, which the web preset defines, so a test can send events of a second kind. */
	private void enableVisitorKind() throws Exception {
		Reply reply = owner.client().put("/api/v1/projects/" + projectId + "/actor-kinds/visitor",
			"{\"expectedRevision\":0,\"preset\":\"web\"}");
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
	}

	@Test
	void actorIdsAreReadWithinTheirKind() throws Exception {
		enableVisitorKind();
		ingest(projectId, event("purchase", H0.plusSeconds(900), 5.0, "a1", "\"region\":\"eu\",\"visitor_id\":\"a1\"", "visitor"));

		JsonNode visitorsById = run(query("count", "1h", ",\"group_by\":[\"actor_id\"],\"actor_kind\":\"visitor\""));
		assertThat(values(seriesOf(visitorsById, "actor_id", "a1"))).containsExactly(1.0, 0.0, 0.0);
		JsonNode actorsById = run(query("count", "1h", ",\"group_by\":[\"actor_id\"],\"actor_kind\":\"actor\""));
		assertThat(values(seriesOf(actorsById, "actor_id", "a1"))).containsExactly(1.0, 1.0, 0.0);

		assertThat(onlySeries(run(query("unique_actors", "1d", "")))).containsExactly(4.0);
		assertThat(onlySeries(run(query("unique_actors", "1d", ",\"actor_kind\":\"actor\"")))).containsExactly(3.0);

		String loggedIn = ",\"cohort\":{\"event_name\":\"login\"}";
		assertThat(total(query("count", "1d", loggedIn))).isEqualTo(2.0);
		assertThat(total(query("count", "1d", loggedIn + ",\"actor_kind\":\"actor\""))).isEqualTo(2.0);
		assertThat(total(query("count", "1d", loggedIn + ",\"actor_kind\":\"visitor\""))).isEqualTo(0.0);

		assertThat(suggested(suggestions("actor_id", "?actor_kind=visitor"))).containsExactly("a1=1");
	}

	@Test
	void anotherProjectsIdenticalActorIdNeverMatches() throws Exception {
		UUID otherProjectId = ProjectFixtures.createProject(owner, orgId, "web-other");
		ingest(otherProjectId, event("purchase", H0.plusSeconds(60), 1.0, "a1", "\"region\":\"eu\""),
			event("purchase", H0.plusSeconds(120), 1.0, "a4", "\"region\":\"eu\""));

		assertThat(onlySeries(run(query("unique_actors", "1d", "")))).containsExactly(3.0);
		assertThat(onlySeries(run(query("unique_actors", "1d", ",\"actor_kind\":\"actor\"")))).containsExactly(3.0);
		assertThat(total(query("count", "1d", filter("actor_id", "eq", "\"a4\"") + ",\"actor_kind\":\"actor\""))).isEqualTo(0.0);
	}

	@Test
	void actorKindIsRequiredWithActorIdAndMustBeEnabled() throws Exception {
		String path = "/api/v1/projects/" + projectId + "/query";
		assertProblem(owner.client().post(path, query("count", "1h", ",\"group_by\":[\"actor_id\"]")), 400, "invalid_query");
		assertProblem(owner.client().post(path, query("count", "1h", ",\"actor_kind\":\"Visitor\"")), 400, "invalid_query");
		assertProblem(owner.client().post(path, query("count", "1h", ",\"actor_kind\":\"player\"")), 400, "unknown_actor_kind");
		assertProblem(suggestions("actor_id", ""), 400, "invalid_query");
		assertProblem(suggestions("actor_id", "?actor_kind=player"), 400, "unknown_actor_kind");
	}

	private void ingest(UUID targetProject, String... events) throws Exception {
		EventFixtures.ingest(port, jdbcTemplate, targetProject, events);
	}

	private String query(String aggregation, String interval, String extra) {
		return "{\"event_name\":\"purchase\",\"aggregation\":\"" + aggregation + "\",\"interval\":\"" + interval
			+ "\",\"from\":\"" + H0 + "\",\"to\":\"" + H0.plus(3, ChronoUnit.HOURS) + "\"" + extra + "}";
	}

	private JsonNode run(String body) throws Exception {
		Reply reply = owner.client().post("/api/v1/projects/" + projectId + "/query", body);
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body();
	}

	private static List<Double> onlySeries(JsonNode response) {
		assertThat(response.get("series").size()).isEqualTo(1);
		return values(response.get("series").get(0));
	}

	private static JsonNode seriesOf(JsonNode response, String property, String value) {
		for (JsonNode series : response.get("series")) {
			if (value.equals(series.get("group").get(property).asString())) {
				return series;
			}
		}
		throw new AssertionError("no series for " + property + "=" + value + " in " + response);
	}

	/** A filter every purchase passes, so it forces the raw table without changing the answer. */
	private static final String FORCE_RAW = ",\"filters\":[{\"property\":\"region\",\"op\":\"neq\",\"value\":\"nowhere\"}]";

	@Test
	void countsPerBucketWithEmptyBucketsFilled() throws Exception {
		JsonNode response = run(query("count", "1h", ""));
		assertThat(response.get("interval").asString()).isEqualTo("1h");
		assertThat(Instant.parse(response.get("from").asString())).isEqualTo(H0);
		assertThat(Instant.parse(response.get("to").asString())).isEqualTo(H0.plus(3, ChronoUnit.HOURS));
		assertThat(response.get("timestamps").size()).isEqualTo(3);
		assertThat(response.get("timestamps").get(0).asLong()).isEqualTo(H0.getEpochSecond());
		assertThat(response.get("timestamps").get(1).asLong()).isEqualTo(H0.getEpochSecond() + 3600);
		assertThat(onlySeries(response)).containsExactly(2.0, 2.0, 1.0);
		assertThat(response.get("series").get(0).get("group").size()).isZero();

		JsonNode longer = run("{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"interval\":\"1h\",\"from\":\"" + H0
			+ "\",\"to\":\"" + H0.plus(4, ChronoUnit.HOURS) + "\"}");
		assertThat(onlySeries(longer)).containsExactly(2.0, 2.0, 1.0, 0.0);
	}

	private static JsonNode seriesForKey(JsonNode response, String key, String property, String value) {
		for (JsonNode series : response.get("series")) {
			boolean sameGroup = property == null ? series.get("group").isEmpty()
				: value.equals(series.get("group").get(property).asString());
			if (sameGroup && key.equals(series.get("metric").asString())) {
				return series;
			}
		}
		throw new AssertionError("no series " + key + " for " + property + "=" + value + " in " + response);
	}

	@Test
	void metricsWithAnIntervalReturnOneSeriesPerKeyOnSharedTimestamps() throws Exception {
		String metrics = ",\"metrics\":[{\"key\":\"orders\",\"aggregation\":\"count\"},"
			+ "{\"key\":\"revenue\",\"aggregation\":\"sum\"},{\"key\":\"typical\",\"aggregation\":\"avg\"}]";
		String body = "{\"event_name\":\"purchase\",\"interval\":\"1h\",\"from\":\"" + H0 + "\",\"to\":\""
			+ H0.plus(3, ChronoUnit.HOURS) + "\"" + metrics + "}";
		JsonNode response = run(body);

		assertThat(response.get("timestamps").size()).isEqualTo(3);
		assertThat(response.get("series").size()).isEqualTo(3);
		assertThat(values(seriesForKey(response, "orders", null, null))).containsExactly(2.0, 2.0, 1.0);
		assertThat(values(seriesForKey(response, "revenue", null, null))).containsExactly(30.0, 30.0, 40.0);
		assertThat(values(seriesForKey(response, "typical", null, null))).containsExactly(15.0, 30.0, 40.0);
		assertThat(response.has("columns")).isFalse();
	}

	@Test
	void groupedMetricsSeriesRankGroupsByTheFirstMetric() throws Exception {
		String body = "{\"event_name\":\"purchase\",\"interval\":\"1h\",\"group_by\":[\"region\"],\"from\":\"" + H0
			+ "\",\"to\":\"" + H0.plus(3, ChronoUnit.HOURS) + "\",\"metrics\":[{\"key\":\"orders\","
			+ "\"aggregation\":\"count\"},{\"key\":\"revenue\",\"aggregation\":\"sum\"}]}";
		JsonNode response = run(body);

		assertThat(response.get("series").size()).isEqualTo(6);
		assertThat(response.get("total_rows").asLong()).isEqualTo(3);
		assertThat(values(seriesForKey(response, "orders", "region", "eu"))).containsExactly(1.0, 2.0, 0.0);
		assertThat(values(seriesForKey(response, "revenue", "region", "us"))).containsExactly(20.0, 0.0, 0.0);
	}

	@Test
	void rollupAndRawTableGiveTheSameResults() throws Exception {
		for (String aggregation : new String[] {"count", "sum", "avg", "min", "max"}) {
			for (String interval : new String[] {"1h", "1d"}) {
				List<Double> fromRollup = onlySeries(run(query(aggregation, interval, "")));
				List<Double> fromRaw = onlySeries(run(query(aggregation, interval, FORCE_RAW)));
				assertThat(fromRaw).as(aggregation + " " + interval).isEqualTo(fromRollup);
			}
		}
		assertThat(onlySeries(run(query("sum", "1h", "")))).containsExactly(30.0, 30.0, 40.0);
		assertThat(onlySeries(run(query("avg", "1h", "")))).containsExactly(15.0, 30.0, 40.0);
		assertThat(onlySeries(run(query("min", "1h", "")))).containsExactly(10.0, 30.0, 40.0);
		assertThat(onlySeries(run(query("max", "1h", "")))).containsExactly(20.0, 30.0, 40.0);
	}

	@Test
	void emptyBucketsReadNullForAveragesAndMinimums() throws Exception {
		String body = "{\"event_name\":\"purchase\",\"aggregation\":\"avg\",\"interval\":\"1h\",\"from\":\"" + H0 + "\",\"to\":\""
			+ H0.plus(4, ChronoUnit.HOURS) + "\"}";
		assertThat(onlySeries(run(body))).containsExactly(15.0, 30.0, 40.0, null);
		assertThat(onlySeries(run(body.replace("\"avg\"", "\"min\"")))).containsExactly(10.0, 30.0, 40.0, null);
		assertThat(onlySeries(run(body.replace("\"avg\"", "\"sum\"")))).containsExactly(30.0, 30.0, 40.0, 0.0);
	}

	@Test
	void bucketsBeforeTheFirstEventAreGapsAndLaterEmptyBucketsStayZero() throws Exception {
		String range = "\"from\":\"" + H0.minus(2, ChronoUnit.HOURS) + "\",\"to\":\"" + H0.plus(4, ChronoUnit.HOURS) + "\"";
		String body = "{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"interval\":\"1h\"," + range;
		assertThat(onlySeries(run(body + "}"))).containsExactly(null, null, 2.0, 2.0, 1.0, 0.0);
		assertThat(onlySeries(run(body + FORCE_RAW + "}"))).containsExactly(null, null, 2.0, 2.0, 1.0, 0.0);
	}

	@Test
	void minuteBucketsComeFromTheRawTable() throws Exception {
		JsonNode response = run("{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"interval\":\"5m\",\"from\":\""
			+ H0 + "\",\"to\":\"" + H0.plus(1, ChronoUnit.HOURS) + "\"}");
		List<Double> counts = onlySeries(response);
		assertThat(counts).hasSize(12);
		assertThat(counts.get(1)).isEqualTo(1.0);
		assertThat(counts.get(7)).isEqualTo(1.0);
		assertThat(counts.stream().filter(Objects::nonNull).mapToDouble(Double::doubleValue).sum()).isEqualTo(2.0);
	}

	@Test
	void rateIsTheBucketCountPerUnit() throws Exception {
		String range = "\"from\":\"" + H0 + "\",\"to\":\"" + H0.plus(1, ChronoUnit.HOURS) + "\"";
		List<Double> perMinute = onlySeries(run("{\"event_name\":\"purchase\",\"aggregation\":\"rate\",\"per\":\"1m\","
			+ "\"interval\":\"5m\"," + range + "}"));
		assertThat(perMinute).hasSize(12);
		assertThat(perMinute.get(1)).isCloseTo(0.2, within(1e-9));
		assertThat(perMinute.get(7)).isCloseTo(0.2, within(1e-9));
		assertThat(perMinute.get(0)).isNull();
		assertThat(perMinute.get(2)).isEqualTo(0.0);

		List<Double> perHour = onlySeries(run("{\"event_name\":\"purchase\",\"aggregation\":\"rate\",\"per\":\"1h\","
			+ "\"interval\":\"5m\"," + range + "}"));
		assertThat(perHour.get(1)).isCloseTo(12.0, within(1e-9));
	}

	@Test
	void rateFromTheRollupMatchesTheRawTable() throws Exception {
		String body = "{\"event_name\":\"purchase\",\"aggregation\":\"rate\",\"per\":\"1m\",\"interval\":\"1h\",\"from\":\""
			+ H0 + "\",\"to\":\"" + H0.plus(3, ChronoUnit.HOURS) + "\"";
		List<Double> fromRollup = onlySeries(run(body + "}"));
		List<Double> fromRaw = onlySeries(run(body + FORCE_RAW + "}"));
		assertThat(fromRollup).containsExactly(2 / 60.0, 2 / 60.0, 1 / 60.0);
		assertThat(fromRaw).isEqualTo(fromRollup);
	}

	@Test
	void rateOfTheBucketThatIsStillFillingDividesByTheTimeElapsedInIt() throws Exception {
		Instant bucketStart = Instant.now().truncatedTo(ChronoUnit.HOURS);
		ingest(projectId, event("filling", bucketStart, null, null, ""), event("filling", bucketStart, null, null, ""));
		String body = "{\"event_name\":\"filling\",\"aggregation\":\"rate\",\"per\":\"1s\",\"interval\":\"1h\",\"from\":\""
			+ bucketStart.minus(2, ChronoUnit.HOURS) + "\",\"to\":\"" + bucketStart.plus(1, ChronoUnit.HOURS) + "\"";
		long elapsedBefore = Math.max(1, Instant.now().getEpochSecond() - bucketStart.getEpochSecond());
		List<Double> fromRollup = onlySeries(run(body + "}"));
		List<Double> fromRaw = onlySeries(run(body + FORCE_RAW + "}"));
		long elapsedAfter = Instant.now().getEpochSecond() - bucketStart.getEpochSecond();
		for (List<Double> rates : List.of(fromRollup, fromRaw)) {
			assertThat(rates).hasSize(3);
			assertThat(rates.get(2)).isBetween(2.0 / Math.min(elapsedAfter, 3600), 2.0 / elapsedBefore);
		}
	}

	@Test
	void rateOverTheWholeRangeDividesByTheExactRange() throws Exception {
		JsonNode response = run("{\"event_name\":\"purchase\",\"metrics\":[{\"key\":\"per_minute\",\"aggregation\":\"rate\","
			+ "\"per\":\"1m\"}],\"from\":\"" + H0.plusSeconds(1800) + "\",\"to\":\"" + H0.plusSeconds(4500) + "\"}");
		assertThat(response.get("rows").get(0).get(0).asDouble()).isCloseTo(2.0 / 45.0, within(1e-9));
	}

	@Test
	void minIntervalRaisesTheAutoIntervalAndRejectsANarrowerFixedOne() throws Exception {
		String range = "\"from\":\"" + H0 + "\",\"to\":\"" + H0.plus(3, ChronoUnit.HOURS) + "\"";
		JsonNode raised = run("{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"min_interval\":\"5m\"," + range + "}");
		assertThat(raised.get("interval").asString()).isEqualTo("5m");
		JsonNode untouched = run("{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"min_interval\":\"5s\"," + range + "}");
		assertThat(untouched.get("interval").asString()).isEqualTo("15s");
		assertProblem(owner.client().post("/api/v1/projects/" + projectId + "/query",
			"{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"interval\":\"1m\",\"min_interval\":\"5m\"," + range + "}"),
			400, "invalid_query");
	}

	@Test
	void autoIntervalAndRangeRounding() throws Exception {
		JsonNode response = run("{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"from\":\""
			+ H0.plusSeconds(1000) + "\",\"to\":\"" + H0.plus(3, ChronoUnit.HOURS).minusSeconds(500) + "\"}");
		assertThat(response.get("interval").asString()).isEqualTo("15s");
		assertThat(Instant.parse(response.get("from").asString())).isEqualTo(H0.plusSeconds(990));
		assertThat(onlySeries(response).stream().filter(Objects::nonNull).mapToDouble(Double::doubleValue).sum()).isEqualTo(4.0);
	}

	@Test
	void uniqueActorsIgnoreEventsWithoutAnActor() throws Exception {
		assertThat(onlySeries(run(query("unique_actors", "1h", "")))).containsExactly(2.0, 2.0, 0.0);
	}

	@Test
	void percentilesAndPropertyAggregations() throws Exception {
		assertThat(onlySeries(run(query("p95", "1h", "")))).containsExactly(19.5, 30.0, 40.0);
		assertThat(onlySeries(run(query("sum", "1h", ",\"property\":\"items\"")))).containsExactly(6.0, 6.0, null);
		assertThat(onlySeries(run(query("max", "1h", ",\"property\":\"items\"")))).containsExactly(4.0, 6.0, null);
		assertThat(onlySeries(run(query("avg", "1h", ",\"property\":\"region\"")))).containsExactly(null, null, null);
	}

	@Test
	void groupByReturnsOneSeriesPerValue() throws Exception {
		JsonNode response = run(query("count", "1h", ",\"group_by\":[\"region\"]"));
		assertThat(response.get("series").size()).isEqualTo(3);
		assertThat(values(seriesOf(response, "region", "eu"))).containsExactly(1.0, 2.0, 0.0);
		assertThat(values(seriesOf(response, "region", "us"))).containsExactly(1.0, 0.0, 0.0);
		assertThat(values(seriesOf(response, "region", "Eu-West"))).containsExactly(null, null, 1.0);

		JsonNode twoFields = run(query("sum", "1d", ",\"group_by\":[\"region\",\"plan\"]"));
		JsonNode euPro = null;
		for (JsonNode series : twoFields.get("series")) {
			if ("eu".equals(series.get("group").get("region").asString()) && "pro".equals(series.get("group").get("plan").asString())) {
				euPro = series;
			}
		}
		assertThat(euPro).isNotNull();
		assertThat(values(euPro).stream().filter(Objects::nonNull).mapToDouble(Double::doubleValue).sum()).isEqualTo(40.0);

		JsonNode byActor = run(query("count", "1h", ",\"group_by\":[\"actor_id\"],\"actor_kind\":\"actor\""));
		assertThat(values(seriesOf(byActor, "actor_id", "a1"))).containsExactly(1.0, 1.0, 0.0);
		assertThat(byActor.get("series").size()).isEqualTo(3);
	}

	@Test
	void groupedSeriesAreCutByThePlottedMetricAndTheCutIsReported() throws Exception {
		List<String> events = new ArrayList<>();
		for (int index = 0; index < 50; index++) {
			events.add(event("bulk", H0.plusSeconds(60 + index), 1.0, "a1", "\"route\":\"r" + String.format("%02d", index) + "\""));
		}
		events.add(event("bulk", H0.plusSeconds(200), 1000.0, "a1", "\"route\":\"zz-big\""));
		ingest(projectId, events.toArray(String[]::new));
		String range = ",\"from\":\"" + H0 + "\",\"to\":\"" + H0.plus(1, ChronoUnit.HOURS) + "\",\"group_by\":[\"route\"]}";

		JsonNode bySum = run("{\"event_name\":\"bulk\",\"aggregation\":\"sum\",\"interval\":\"1h\"" + range);
		JsonNode byCount = run("{\"event_name\":\"bulk\",\"aggregation\":\"count\",\"interval\":\"1h\"" + range);

		assertThat(bySum.get("series").size()).isEqualTo(50);
		assertThat(bySum.get("truncated").asBoolean()).isTrue();
		assertThat(bySum.get("total_rows").asLong()).isEqualTo(51);
		assertThat(values(seriesOf(bySum, "route", "zz-big"))).containsExactly(1000.0);
		assertThat(byCount.get("truncated").asBoolean()).isTrue();
	}

	@Test
	void groupedSeriesThatFitAreNotTruncatedAndUngroupedOnesHaveNoFlag() throws Exception {
		JsonNode grouped = run(query("count", "1h", ",\"group_by\":[\"region\"]"));
		JsonNode ungrouped = run(query("count", "1h", ""));

		assertThat(grouped.get("truncated").asBoolean()).isFalse();
		assertThat(grouped.get("total_rows").asLong()).isEqualTo(3);
		assertThat(ungrouped.has("truncated")).isFalse();
	}

	@Test
	void aTableOverTheExactRangeIgnoresDataOutsideIt() throws Exception {
		String body = "{\"event_name\":\"purchase\",\"metrics\":[{\"key\":\"total\",\"aggregation\":\"count\"}],\"from\":\""
			+ H0.plusSeconds(1800) + "\",\"to\":\"" + H0.plusSeconds(4500) + "\"}";

		JsonNode response = run(body);

		assertThat(response.get("rows").get(0).get(0).asDouble()).isEqualTo(2.0);
	}

	@Test
	void groupByWithNoMatchingEventsHasNoSeries() throws Exception {
		JsonNode response = run("{\"event_name\":\"missing\",\"aggregation\":\"count\",\"interval\":\"1h\",\"from\":\"" + H0
			+ "\",\"to\":\"" + H0.plus(2, ChronoUnit.HOURS) + "\",\"group_by\":[\"region\"]}");
		assertThat(response.get("series").size()).isZero();
	}

	@Test
	void everyFilterOperator() throws Exception {
		assertThat(total(query("count", "1d", filter("region", "eq", "\"eu\"")))).isEqualTo(3.0);
		assertThat(total(query("count", "1d", filter("region", "neq", "\"eu\"")))).isEqualTo(2.0);
		assertThat(total(query("count", "1d", filter("region", "in", "[\"eu\",\"us\"]")))).isEqualTo(4.0);
		assertThat(total(query("count", "1d", filter("region", "contains", "\"E\"")))).isEqualTo(1.0);
		assertThat(total(query("count", "1d", filter("region", "contains", "\"e\"")))).isEqualTo(4.0);
		assertThat(total(query("count", "1d", filter("items", "gt", "3")))).isEqualTo(2.0);
		assertThat(total(query("count", "1d", filter("items", "lt", "3")))).isEqualTo(1.0);
		assertThat(total(query("count", "1d", filter("items", "eq", "4")))).isEqualTo(1.0);
		assertThat(total(query("count", "1d", filter("actor_id", "eq", "\"a1\"") + ",\"actor_kind\":\"actor\""))).isEqualTo(2.0);
		assertThat(total(query("count", "1d", filter("region", "eq", "\"eu\"")
			.replace("]", ",{\"property\":\"plan\",\"op\":\"eq\",\"value\":\"free\"}]")))).isEqualTo(0.0);
	}

	@Test
	void textOperatorsAreAllCaseSensitive() throws Exception {
		assertThat(total(query("count", "1d", filter("region", "eq", "\"EU\"")))).isEqualTo(0.0);
		assertThat(total(query("count", "1d", filter("region", "neq", "\"EU\"")))).isEqualTo(5.0);
		assertThat(total(query("count", "1d", filter("region", "starts_with", "\"eu\"")))).isEqualTo(3.0);
		assertThat(total(query("count", "1d", filter("region", "starts_with", "\"EU\"")))).isEqualTo(0.0);
		assertThat(total(query("count", "1d", filter("region", "ends_with", "\"West\"")))).isEqualTo(1.0);
		assertThat(total(query("count", "1d", filter("region", "ends_with", "\"west\"")))).isEqualTo(0.0);
		assertThat(total(query("count", "1d", filter("region", "in", "[\"EU\"]")))).isEqualTo(0.0);
	}

	@Test
	void eqAndNeqTreatAMissingPropertyAsEmptyText() throws Exception {
		assertThat(total(query("count", "1d", filter("plan", "neq", "\"pro\"")))).isEqualTo(3.0);
		assertThat(total(query("count", "1d", filter("plan", "eq", "\"\"")))).isEqualTo(2.0);
		assertThat(total(query("count", "1d", filter("plan", "eq", "\"pro\"")))).isEqualTo(2.0);
		assertThat(total(query("count", "1d", filter("nothing", "neq", "\"x\"")))).isEqualTo(5.0);
	}

	@Test
	void sumOfAPropertyNoEventHasIsAGapAndPercentilesAreStable() throws Exception {
		assertThat(onlySeries(run(query("sum", "1h", ",\"property\":\"plan\"")))).containsExactly(null, null, null);
		assertThat(onlySeries(run(query("sum", "1h", ",\"property\":\"nothing\"")))).containsExactly(null, null, null);
		List<Double> first = onlySeries(run(query("p95", "1h", "")));
		for (int attempt = 0; attempt < 5; attempt++) {
			assertThat(onlySeries(run(query("p95", "1h", "")))).isEqualTo(first);
		}
	}

	private static String filter(String property, String op, String value) {
		return ",\"filters\":[{\"property\":\"" + property + "\",\"op\":\"" + op + "\",\"value\":" + value + "}]";
	}

	private double total(String body) throws Exception {
		return onlySeries(run(body)).stream().filter(Objects::nonNull).mapToDouble(Double::doubleValue).sum();
	}

	@Test
	void hostileValuesAreMatchedLiterally() throws Exception {
		ingest(projectId, event("purchase", H0.plusSeconds(60), 1.0, "a9", "\"region\":\"x' OR '1'='1\""));
		assertThat(total(query("count", "1d", filter("region", "eq", "\"x' OR '1'='1\"")))).isEqualTo(1.0);
		assertThat(total(query("count", "1d", filter("region", "eq", "\"' OR 1=1 --\"")))).isEqualTo(0.0);
		assertThat(total(query("count", "1d", filter("region", "contains", "\"%\"")))).isEqualTo(0.0);
	}

	@Test
	void hostilePropertyNamesAreRejected() throws Exception {
		for (String name : new String[] {"region`) OR 1=1 --", "a.b", "a b"}) {
			assertProblem(owner.client().post("/api/v1/projects/" + projectId + "/query",
				query("count", "1h", ",\"group_by\":[\"" + name + "\"]")), 400, "invalid_query");
			assertProblem(owner.client().post("/api/v1/projects/" + projectId + "/query",
				query("count", "1h", filter(name, "eq", "\"x\""))), 400, "invalid_query");
		}
	}

	@Test
	void queriesNeverSeeAnotherProjectsEvents() throws Exception {
		UUID other = ProjectFixtures.createProject(owner, orgId, "other");
		ingest(other, event("purchase", H0.plusSeconds(60), 1000.0, "z", "\"region\":\"eu\""));
		assertThat(onlySeries(run(query("count", "1h", "")))).containsExactly(2.0, 2.0, 1.0);
		Reply otherReply = owner.client().post("/api/v1/projects/" + other + "/query", query("sum", "1h", ""));
		assertThat(otherReply.body().get("series").get(0).get("values").get(0).asDouble()).isEqualTo(1000.0);
	}

	@Test
	void badQueriesAreInvalidQueryProblems() throws Exception {
		String path = "/api/v1/projects/" + projectId + "/query";
		Reply unknownAggregation = owner.client().post(path, query("median", "1h", ""));
		assertProblem(unknownAggregation, 400, "invalid_query");
		assertThat(unknownAggregation.body().get("detail").asString()).startsWith("aggregation must be one of");
		assertProblem(owner.client().post(path, query("count", "1h", "").replace(H0.toString(), "soon")), 400, "invalid_query");
		assertProblem(owner.client().post(path, "{\"aggregation\":\"count\",\"from\":\"" + H0 + "\",\"to\":\"" + H0.plusSeconds(60) + "\"}"),
			400, "invalid_query");
		assertProblem(owner.client().post(path, "{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"from\":\"2020-01-01T00:00:00Z\",\"to\":\"2026-01-01T00:00:00Z\"}"),
			400, "invalid_query");
		assertProblem(owner.client().post(path, "{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"interval\":\"1m\",\"from\":\""
			+ H0 + "\",\"to\":\"" + H0.plus(4, ChronoUnit.DAYS) + "\"}"), 400, "invalid_query");
		assertProblem(owner.client().post(path, "not json"), 400, "unreadable_body");
	}

	@Test
	void accessRules() throws Exception {
		String path = "/api/v1/projects/" + projectId + "/query";
		String body = query("count", "1h", "");

		assertProblem(owner.client().post("/api/v1/projects/" + UUID.randomUUID() + "/query", body), 404, "project_not_found");
		assertProblem(owner.client().post(path, body, false), 403, "csrf_invalid");

		Account outsider = accounts().signUp();
		assertProblem(outsider.client().post(path, body), 404, "project_not_found");
		Account orgMember = accounts().signUp();
		accounts().addOrgMember(orgId, orgMember, "MEMBER");
		assertProblem(orgMember.client().post(path, body), 404, "project_not_found");

		jdbcTemplate.update("INSERT INTO project_members (project_id, org_id, user_id, role) VALUES (?, ?, ?, 'VIEWER')",
			projectId, orgId, orgMember.id());
		Reply viewer = orgMember.client().post(path, body);
		assertThat(viewer.status()).isEqualTo(200);
		assertThat(values(viewer.body().get("series").get(0))).containsExactly(2.0, 2.0, 1.0);

		Reply anonymous = new BrowserClient(port).get("/api/v1/projects/" + projectId + "/properties/region/values");
		assertThat(anonymous.status()).isEqualTo(401);
	}

	@Test
	void archivedProjectsAreReadableAndDeletedOnesAreNotFound() throws Exception {
		String path = "/api/v1/projects/" + projectId + "/query";
		jdbcTemplate.update("UPDATE projects SET archived_at = ? WHERE id = ?", Timestamp.from(Instant.now()), projectId);
		assertThat(owner.client().post(path, query("count", "1h", "")).status()).isEqualTo(200);
		assertThat(owner.client().get("/api/v1/projects/" + projectId + "/properties/region/values").status()).isEqualTo(200);

		jdbcTemplate.update("UPDATE projects SET deletion_requested_at = ? WHERE id = ?", Timestamp.from(Instant.now()), projectId);
		assertProblem(owner.client().post(path, query("count", "1h", "")), 404, "project_not_found");
		assertProblem(owner.client().get("/api/v1/projects/" + projectId + "/properties/region/values"), 404, "project_not_found");
	}

	private Reply suggestions(String key, String queryString) throws Exception {
		return owner.client().get("/api/v1/projects/" + projectId + "/properties/" + key + "/values" + queryString);
	}

	private static List<String> suggested(Reply reply) {
		List<String> values = new ArrayList<>();
		for (JsonNode entry : reply.body().get("values")) {
			values.add(entry.get("value").asString() + "=" + entry.get("count").asLong());
		}
		return values;
	}

	@Test
	void propertyValueSuggestions() throws Exception {
		assertThat(suggested(suggestions("region", ""))).containsExactly("eu=4", "Eu-West=1", "us=1");
		assertThat(suggested(suggestions("region", "?prefix=e"))).containsExactly("eu=4", "Eu-West=1");
		assertThat(suggested(suggestions("region", "?prefix=EU-"))).containsExactly("Eu-West=1");
		assertThat(suggested(suggestions("region", "?event_name=purchase"))).containsExactly("eu=3", "Eu-West=1", "us=1");
		assertThat(suggested(suggestions("region", "?event_name=login"))).containsExactly("eu=1");
		assertThat(suggested(suggestions("region", "?limit=1"))).containsExactly("eu=4");
		assertThat(suggested(suggestions("plan", ""))).containsExactly("pro=2", "free=1");
		assertThat(suggested(suggestions("items", ""))).containsExactly("2=1", "4=1", "6=1");
		assertThat(suggested(suggestions("actor_id", "?prefix=a&actor_kind=actor"))).containsExactly("a1=3", "a2=1", "a3=1");
		assertThat(suggested(suggestions("nothing", ""))).isEmpty();
		assertThat(suggested(suggestions("region", "?prefix=%25"))).isEmpty();
	}

	@Test
	void propertyValueSuggestionsRejectBadInput() throws Exception {
		assertProblem(suggestions("region", "?limit=101"), 400, "invalid_query");
		assertProblem(suggestions("region", "?limit=0"), 400, "invalid_query");
		assertProblem(suggestions("bad-key", ""), 400, "invalid_query");
		assertProblem(suggestions("region", "?prefix=" + "x".repeat(129)), 400, "invalid_query");
		assertThat(suggestions("region", "?limit=100").status()).isEqualTo(200);
	}

	private UUID networkProject;

	/**
	 * A second project with heartbeats from two servers, sessions and shop and denial events, for the stage and
	 * pattern queries. Hour 0 to 2 from {@code H0}.
	 */
	private void seedNetwork() throws Exception {
		networkProject = ProjectFixtures.createProject(owner, orgId, "network");
		ingest(networkProject,
			event("heartbeat", H0.plusSeconds(60), null, null, "\"server\":\"s1\",\"players\":10"),
			event("heartbeat", H0.plusSeconds(600), null, null, "\"server\":\"s1\",\"players\":12"),
			event("heartbeat", H0.plusSeconds(120), null, null, "\"server\":\"s2\",\"players\":5"),
			event("heartbeat", H0.plusSeconds(300), null, null, "\"server\":\"s2\",\"players\":7"),
			event("heartbeat", H0.plusSeconds(3700), null, null, "\"server\":\"s1\",\"players\":20"),
			event("heartbeat", H0.plusSeconds(7300), null, null, "\"server\":\"s1\",\"players\":8"),
			event("heartbeat", H0.plusSeconds(7400), null, null, "\"server\":\"s2\",\"players\":3"),
			event("heartbeat", H0.plusSeconds(7500), null, null, "\"server\":\"s2\",\"players\":4"),
			event("session", H0.plusSeconds(100), null, "a1", "\"playtime\":50"),
			event("session", H0.plusSeconds(200), null, "a1", "\"playtime\":100"),
			event("session", H0.plusSeconds(300), null, "a2", "\"playtime\":300"),
			event("session", H0.plusSeconds(400), null, "a3", "\"playtime\":200"),
			event("shop-purchase", H0.plusSeconds(100), 5.0, null, "\"item\":\"sword\""),
			event("shop-purchase", H0.plusSeconds(200), 5.0, null, "\"item\":\"bow\""),
			event("shop-denied", H0.plusSeconds(300), null, null, "\"item\":\"sword\""),
			event("login-denied", H0.plusSeconds(3700), null, null, "\"reason\":\"banned\""),
			event("login-denied", H0.plusSeconds(3800), null, null, "\"reason\":\"banned\""),
			event("login-denied", H0.plusSeconds(3900), null, null, "\"reason\":\"full\""),
			event("shop-refund", H0.plusSeconds(4000), null, null, "\"item\":\"bow\""));
	}

	private JsonNode runNetwork(String selector, String aggregation, String extra) throws Exception {
		return runNetwork("{" + (selector.isEmpty() ? "" : selector + ",") + "\"aggregation\":\"" + aggregation + "\",\"interval\":\"1h\",\"from\":\""
			+ H0 + "\",\"to\":\"" + H0.plus(3, ChronoUnit.HOURS) + "\"" + extra + "}");
	}

	private JsonNode runNetwork(String body) throws Exception {
		Reply reply = owner.client().post("/api/v1/projects/" + networkProject + "/query", body);
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body();
	}

	private Reply postNetwork(String body) throws Exception {
		return owner.client().post("/api/v1/projects/" + networkProject + "/query", body);
	}

	private static final String HEARTBEAT = "\"event_name\":\"heartbeat\"";

	private static String nameFilter(String op, String value) {
		return "\"filters\":[{\"property\":\"event_name\",\"op\":\"" + op + "\",\"value\":" + value + "}]";
	}

	@Test
	void latestPerServerSummedAcrossServersIsTheNetworkWideCount() throws Exception {
		seedNetwork();
		String inner = ",\"inner\":{\"group_by\":[\"server\"],\"aggregation\":\"latest\",\"property\":\"players\"}";
		assertThat(onlySeries(runNetwork(HEARTBEAT, "sum", inner))).containsExactly(19.0, 20.0, 12.0);
		assertThat(onlySeries(runNetwork(HEARTBEAT, "max", inner))).containsExactly(12.0, 20.0, 8.0);
		assertThat(onlySeries(runNetwork(HEARTBEAT, "count", inner))).containsExactly(2.0, 1.0, 2.0);
		assertThat(onlySeries(runNetwork(HEARTBEAT, "sum", ""))).containsExactly(0.0, 0.0, 0.0);
		assertThat(onlySeries(runNetwork(HEARTBEAT, "sum", ",\"property\":\"players\""))).containsExactly(34.0, 20.0, 15.0);
	}

	@Test
	void totalOfPerWorldSnapshotsIsTheLatestSampleOfEachWorldNotTheSumOfSamples() throws Exception {
		networkProject = ProjectFixtures.createProject(owner, orgId, "storage");
		List<String> events = new ArrayList<>();
		for (int hour = 0; hour < 2; hour++) {
			for (int sample = 0; sample < 12; sample++) {
				Instant at = H0.plusSeconds(hour * 3600L + sample * 300L);
				events.add(event("server_world_storage_bytes", at, 1000.0 + hour * 1000 + sample * 10, null, "\"world\":\"overworld\""));
				events.add(event("server_world_storage_bytes", at, 500.0 + hour * 1000 + sample, null, "\"world\":\"nether\""));
			}
		}
		ingest(networkProject, events.toArray(new String[0]));
		String storage = "\"event_name\":\"server_world_storage_bytes\"";
		String latestPerWorld = ",\"inner\":{\"group_by\":[\"world\"],\"aggregation\":\"latest\"}";
		assertThat(onlySeries(runNetwork(storage, "sum", latestPerWorld))).containsExactly(1110.0 + 511.0, 2110.0 + 1511.0, 0.0);
		assertThat(onlySeries(runNetwork(storage, "sum", "")).get(0)).isGreaterThan(1621.0);
	}

	@Test
	void latestAloneIsPerBucketAndGroup() throws Exception {
		seedNetwork();
		JsonNode response = runNetwork(HEARTBEAT, "latest", ",\"property\":\"players\",\"group_by\":[\"server\"]");
		assertThat(values(seriesOf(response, "server", "s1"))).containsExactly(12.0, 20.0, 8.0);
		assertThat(values(seriesOf(response, "server", "s2"))).containsExactly(7.0, null, 4.0);
	}

	@Test
	void twoStageQueryKeepsOuterGroups() throws Exception {
		seedNetwork();
		String inner = ",\"group_by\":[\"server\"],\"inner\":{\"group_by\":[\"server\"],\"aggregation\":\"max\",\"property\":\"players\"}";
		JsonNode response = runNetwork(HEARTBEAT, "sum", inner);
		assertThat(values(seriesOf(response, "server", "s1"))).containsExactly(12.0, 20.0, 8.0);
		assertThat(values(seriesOf(response, "server", "s2"))).containsExactly(7.0, 0.0, 4.0);
	}

	@Test
	void medianOfPerActorMaximums() throws Exception {
		seedNetwork();
		String inner = ",\"inner\":{\"group_by\":[\"actor_id\"],\"aggregation\":\"max\",\"property\":\"playtime\"},\"actor_kind\":\"actor\"";
		assertThat(onlySeries(runNetwork("\"event_name\":\"session\"", "p50", inner))).containsExactly(200.0, null, null);
		assertThat(onlySeries(runNetwork("\"event_name\":\"session\"", "avg", inner))).containsExactly(200.0, null, null);
	}

	@Test
	void eventNamePatternFilters() throws Exception {
		seedNetwork();
		assertThat(onlySeries(runNetwork("", "count", "," + nameFilter("starts_with", "\"shop-\"")))).containsExactly(3.0, 1.0, 0.0);
		assertThat(onlySeries(runNetwork("", "count", "," + nameFilter("ends_with", "\"-denied\"")))).containsExactly(1.0, 3.0, 0.0);
		assertThat(onlySeries(runNetwork("", "count", "," + nameFilter("contains", "\"denied\"")))).containsExactly(1.0, 3.0, 0.0);
		assertThat(onlySeries(runNetwork("", "count", "," + nameFilter("in", "[\"shop-purchase\",\"shop-refund\"]")))).containsExactly(2.0, 1.0, 0.0);
		assertThat(onlySeries(runNetwork("", "count", "," + nameFilter("eq", "\"session\"")))).containsExactly(4.0, 0.0, 0.0);
		assertThat(onlySeries(runNetwork("", "sum", "," + nameFilter("starts_with", "\"shop-\"")))).containsExactly(10.0, 0.0, 0.0);
	}

	@Test
	void likeWildcardsMatchLiterally() throws Exception {
		seedNetwork();
		assertThat(onlySeries(runNetwork("", "count", "," + nameFilter("starts_with", "\"shop-%\"")))).containsExactly(0.0, 0.0, 0.0);
		assertThat(onlySeries(runNetwork("", "count", "," + nameFilter("starts_with", "\"%\"")))).containsExactly(0.0, 0.0, 0.0);
		assertThat(onlySeries(runNetwork("", "count", "," + nameFilter("ends_with", "\"_denied\"")))).containsExactly(0.0, 0.0, 0.0);
		assertThat(onlySeries(runNetwork("", "count", "," + nameFilter("contains", "\"%\"")))).containsExactly(0.0, 0.0, 0.0);
	}

	@Test
	void groupByEventName() throws Exception {
		seedNetwork();
		JsonNode response = runNetwork("", "count", "," + nameFilter("ends_with", "\"-denied\"") + ",\"group_by\":[\"event_name\"]");
		assertThat(response.get("series").size()).isEqualTo(2);
		assertThat(values(seriesOf(response, "event_name", "shop-denied"))).containsExactly(1.0, 0.0, 0.0);
		assertThat(values(seriesOf(response, "event_name", "login-denied"))).containsExactly(null, 3.0, 0.0);
	}

	@Test
	void groupByEventNameWithTheExactName() throws Exception {
		seedNetwork();
		JsonNode response = runNetwork("\"event_name\":\"session\"", "count", ",\"group_by\":[\"event_name\"]");
		assertThat(values(seriesOf(response, "event_name", "session"))).containsExactly(4.0, 0.0, 0.0);
	}

	@Test
	void uniqueOverAPropertyCountsDistinctValues() throws Exception {
		seedNetwork();
		assertThat(onlySeries(runNetwork(HEARTBEAT, "unique", ",\"property\":\"server\""))).containsExactly(2.0, 1.0, 2.0);
		assertThat(onlySeries(runNetwork("", "unique", ",\"property\":\"item\"," + nameFilter("starts_with", "\"shop-\""))))
			.containsExactly(2.0, 1.0, 0.0);
		assertThat(onlySeries(runNetwork(HEARTBEAT, "unique", ",\"property\":\"missing\""))).containsExactly(0.0, 0.0, 0.0);
	}

	@Test
	void invalidStageAndSelectorCombinationsAreBadRequests() throws Exception {
		seedNetwork();
		String window = ",\"interval\":\"1h\",\"from\":\"" + H0 + "\",\"to\":\"" + H0.plus(3, ChronoUnit.HOURS) + "\"}";
		String inner = ",\"inner\":{\"group_by\":[\"server\"],\"aggregation\":\"latest\",\"property\":\"players\"}";
		String[] bodies = {
			"{\"aggregation\":\"count\"" + window,
			"{" + HEARTBEAT + ",\"aggregation\":\"count\"," + nameFilter("eq", "\"session\"") + window,
			"{" + HEARTBEAT + ",\"aggregation\":\"unique_actors\"" + inner + window,
			"{" + HEARTBEAT + ",\"aggregation\":\"latest\"" + inner + window,
			"{" + HEARTBEAT + ",\"aggregation\":\"sum\",\"property\":\"players\"" + inner + window,
			"{" + HEARTBEAT + ",\"aggregation\":\"sum\",\"inner\":{\"group_by\":[],\"aggregation\":\"count\"}" + window,
			"{" + HEARTBEAT + ",\"aggregation\":\"sum\",\"inner\":{\"group_by\":[\"server\"],\"aggregation\":\"bogus\"}" + window,
			"{" + HEARTBEAT + ",\"aggregation\":\"unique\"" + window,
			"{" + HEARTBEAT + ",\"aggregation\":\"count\",\"property\":\"players\"" + window,
			"{\"aggregation\":\"count\"," + nameFilter("gt", "3") + window};
		for (String body : bodies) {
			assertProblem(postNetwork(body), 400, "invalid_query");
		}
	}
}
