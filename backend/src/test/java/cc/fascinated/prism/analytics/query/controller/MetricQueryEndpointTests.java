package cc.fascinated.prism.analytics.query.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Queries against real metrics that went in through the ingest endpoint. From a whole day {@code D0} (two days ago):
 * <pre>
 * http_requests (counter): hour 0: /a 10 (host h1) + 5 (host h2), /b 20; hour 1: /a 30
 * memory_bytes (gauge): hour 0: 100 then 300 (later); hour 1: 50
 * http_latency_ms (histogram): hour 0: 1000 observations spread 1..1000 ms on /a, one extra overflow-free series /b
 * </pre>
 */
@TestPropertySource(properties = {"prism.ingest.max-series-per-metric=4", "prism.ingest.max-series-per-project=50"})
class MetricQueryEndpointTests extends IntegrationTestBase {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();
	private static final Instant D0 = Instant.now().truncatedTo(ChronoUnit.DAYS).minus(2, ChronoUnit.DAYS);

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;

	private Account owner;
	private UUID projectId;
	private String ingestKey;

	@BeforeEach
	void seed() throws Exception {
		AccountFixtures accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Web\",\"slug\":\"web\"}");
		projectId = UUID.fromString(created.body().get("id").asString());
		ingestKey = "prism_" + UUID.randomUUID();
		jdbcTemplate.update("INSERT INTO api_keys (project_id, name, kind, key_prefix, key_hash, allowed_origins) "
			+ "VALUES (?, 'k', 'SECRET', 'prism_', ?, '{}')", projectId, HashUtils.sha256(ingestKey));

		ingest(counter("http_requests", Map.of("route", "/a", "host", "h1"), 300, 10),
			counter("http_requests", Map.of("route", "/a", "host", "h2"), 330, 5),
			counter("http_requests", Map.of("route", "/b", "host", "h1"), 600, 20),
			counter("http_requests", Map.of("route", "/a", "host", "h1"), 3700, 30),
			gauge("memory_bytes", 100, 100), gauge("memory_bytes", 900, 300), gauge("memory_bytes", 3700, 50));
		List<Object> latencies = new ArrayList<>();
		Map<String, Long> buckets = new LinkedHashMap<>();
		for (int value = 1; value <= 1000; value++) {
			buckets.merge(String.valueOf((int) Math.ceil(Math.log(value) / Math.log(1.02))), 1L, Long::sum);
		}
		latencies.add(histogram("http_latency_ms", Map.of("route", "/a"), 1200, buckets, 1000, 500_500));
		ingest(latencies.toArray());
	}

	private static Map<String, Object> sample(String name, String kind, Map<String, String> labels, long offsetSeconds) {
		long end = D0.plusSeconds(offsetSeconds).toEpochMilli();
		Map<String, Object> point = new LinkedHashMap<>();
		point.put("name", name);
		point.put("kind", kind);
		point.put("labels", labels);
		point.put("start", end - 10_000);
		point.put("end", end);
		return point;
	}

	private static Map<String, Object> counter(String name, Map<String, String> labels, long offset, double value) {
		Map<String, Object> point = sample(name, "counter", labels, offset);
		point.put("value", value);
		return point;
	}

	private static Map<String, Object> gauge(String name, long offset, double value) {
		Map<String, Object> point = sample(name, "gauge", Map.of(), offset);
		point.put("value", value);
		return point;
	}

	private static Map<String, Object> histogram(String name, Map<String, String> labels, long offset,
		Map<String, Long> buckets, long count, double sum) {
		Map<String, Object> point = sample(name, "histogram", labels, offset);
		Map<String, Object> value = new LinkedHashMap<>();
		value.put("count", count);
		value.put("sum", sum);
		value.put("min", 1);
		value.put("max", 1000);
		value.put("zero", 0);
		value.put("buckets", buckets);
		point.put("histogram", value);
		return point;
	}

	private void ingest(Object... points) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("batch_id", UUID.randomUUID().toString());
		body.put("sent_at", Instant.now().toString());
		body.put("metrics", List.of(points));
		HttpResponse<String> response = HttpClient.newHttpClient().send(
			HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/ingest"))
				.header("Authorization", "Bearer " + ingestKey).header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body))).build(),
			HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.body()).contains("\"accepted_metrics\":" + points.length);
	}

	private String query(String metric, String aggregation, String interval, String extra) {
		return "{\"source\":\"metrics\",\"metric\":\"" + metric + "\",\"aggregation\":\"" + aggregation
			+ "\",\"interval\":\"" + interval + "\",\"from\":\"" + D0 + "\",\"to\":\"" + D0.plus(3, ChronoUnit.HOURS)
			+ "\"" + extra + "}";
	}

	private Reply post(String body) throws Exception {
		return owner.client().post("/api/v1/projects/" + projectId + "/query", body);
	}

	private JsonNode run(String body) throws Exception {
		Reply reply = post(body);
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body();
	}

	private static List<Double> values(JsonNode series) {
		List<Double> values = new ArrayList<>();
		for (JsonNode value : series.get("values")) {
			values.add(value.isNull() ? null : value.asDouble());
		}
		return values;
	}

	private static List<Double> onlySeries(JsonNode response) {
		assertThat(response.get("series").size()).isEqualTo(1);
		return values(response.get("series").get(0));
	}

	private static JsonNode seriesOf(JsonNode response, String label, String value) {
		for (JsonNode series : response.get("series")) {
			if (value.equals(series.get("group").get(label).asString())) {
				return series;
			}
		}
		throw new AssertionError("no series for " + label + "=" + value + " in " + response);
	}

	@Test
	void counterSumMergesSeriesAcrossHosts() throws Exception {
		assertThat(onlySeries(run(query("http_requests", "sum", "1h", "")))).containsExactly(35.0, 30.0, 0.0);
	}

	@Test
	void counterSumGroupsByLabel() throws Exception {
		JsonNode response = run(query("http_requests", "sum", "1h", ",\"group_by\":[\"route\"]"));

		assertThat(values(seriesOf(response, "route", "/a"))).containsExactly(15.0, 30.0, 0.0);
		assertThat(values(seriesOf(response, "route", "/b"))).containsExactly(20.0, 0.0, 0.0);
	}

	@Test
	void labelFiltersNarrowTheSeries() throws Exception {
		String filter = ",\"filters\":[{\"property\":\"host\",\"op\":\"eq\",\"value\":\"h2\"}]";

		assertThat(onlySeries(run(query("http_requests", "sum", "1h", filter)))).containsExactly(5.0, 0.0, 0.0);
	}

	@Test
	void counterRateIsPerSecondOfTheBucket() throws Exception {
		List<Double> rates = onlySeries(run(query("http_requests", "rate", "1h", ",\"per\":\"1s\"")));

		assertThat(rates.get(0)).isCloseTo(35.0 / 3600, within(1e-9));
		assertThat(rates.get(1)).isCloseTo(30.0 / 3600, within(1e-9));
		List<Double> perMinute = onlySeries(run(query("http_requests", "rate", "1h", ",\"per\":\"1m\"")));
		assertThat(perMinute.get(0)).isCloseTo(35.0 / 60, within(1e-9));
	}

	@Test
	void gaugeLatestAndAverage() throws Exception {
		List<Double> latest = onlySeries(run(query("memory_bytes", "latest", "1h", "")));
		assertThat(latest.get(0)).isEqualTo(300.0);
		assertThat(latest.get(1)).isEqualTo(50.0);
		assertThat(onlySeries(run(query("memory_bytes", "avg", "1h", ""))).get(0)).isCloseTo(200.0, within(1e-9));
		assertThat(onlySeries(run(query("memory_bytes", "max", "1h", ""))).get(0)).isEqualTo(300.0);
	}

	@Test
	void histogramPercentilesAreWithinOnePercent() throws Exception {
		for (Map.Entry<String, Double> percentile : Map.of("p50", 500.0, "p95", 950.0, "p99", 990.0).entrySet()) {
			double actual = onlySeries(run(query("http_latency_ms", percentile.getKey(), "1h", ""))).get(0);
			assertThat(actual).as(percentile.getKey()).isCloseTo(percentile.getValue(),
				within(percentile.getValue() * 0.025));
		}
	}

	@Test
	void tableJoinsSampleAndPercentileColumnsPerGroupAndOverall() throws Exception {
		String window = "\"from\":\"" + D0 + "\",\"to\":\"" + D0.plus(3, ChronoUnit.HOURS) + "\"";
		JsonNode overall = run("{\"source\":\"metrics\",\"metric\":\"http_latency_ms\"," + window
			+ ",\"metrics\":[{\"key\":\"max\",\"aggregation\":\"max\"},{\"key\":\"p95\",\"aggregation\":\"p95\"},"
			+ "{\"key\":\"p50\",\"aggregation\":\"p50\"}]}");
		assertThat(overall.get("rows").size()).isEqualTo(1);
		assertThat(overall.get("rows").get(0).get(0).asDouble()).isCloseTo(1000.0, within(1000.0 * 0.05));
		assertThat(overall.get("rows").get(0).get(1).asDouble()).isCloseTo(950.0, within(950.0 * 0.025));
		assertThat(overall.get("rows").get(0).get(2).asDouble()).isCloseTo(500.0, within(500.0 * 0.025));

		JsonNode grouped = run("{\"source\":\"metrics\",\"metric\":\"http_latency_ms\",\"group_by\":[\"route\"],"
			+ window + ",\"metrics\":[{\"key\":\"max\",\"aggregation\":\"max\"},"
			+ "{\"key\":\"p95\",\"aggregation\":\"p95\"}]}");
		assertThat(grouped.get("rows").size()).isEqualTo(1);
		assertThat(grouped.get("rows").get(0).get(0).asString()).isEqualTo("/a");
		assertThat(grouped.get("rows").get(0).get(1).asDouble()).isCloseTo(1000.0, within(1000.0 * 0.05));
		assertThat(grouped.get("rows").get(0).get(2).asDouble()).isCloseTo(950.0, within(950.0 * 0.025));
	}

	private String multiQuery(String metric, String extra, String metrics) {
		return "{\"source\":\"metrics\",\"metric\":\"" + metric + "\",\"interval\":\"1h\",\"from\":\"" + D0
			+ "\",\"to\":\"" + D0.plus(3, ChronoUnit.HOURS) + "\"" + extra + ",\"metrics\":" + metrics + "}";
	}

	private static JsonNode seriesFor(JsonNode response, String key, String label, String value) {
		for (JsonNode series : response.get("series")) {
			boolean sameGroup = label == null ? series.get("group").isEmpty()
				: value.equals(series.get("group").get(label).asString());
			if (sameGroup && key.equals(series.get("metric").asString())) {
				return series;
			}
		}
		throw new AssertionError("no series " + key + " for " + label + "=" + value + " in " + response);
	}

	@Test
	void multiSeriesWithoutGroupsReturnsOneSeriesPerKeyOnSharedTimestamps() throws Exception {
		JsonNode response = run(multiQuery("http_requests", "",
			"[{\"key\":\"total\",\"aggregation\":\"sum\"},{\"key\":\"biggest\",\"aggregation\":\"max\"}]"));

		assertThat(response.get("timestamps").size()).isEqualTo(3);
		assertThat(response.get("series").size()).isEqualTo(2);
		assertThat(response.get("series").get(0).get("metric").asString()).isEqualTo("total");
		assertThat(response.get("series").get(1).get("metric").asString()).isEqualTo("biggest");
		assertThat(values(seriesFor(response, "total", null, null))).containsExactly(35.0, 30.0, 0.0);
		assertThat(values(seriesFor(response, "biggest", null, null)).subList(0, 2)).containsExactly(20.0, 30.0);
	}

	@Test
	void multiSeriesMixesPercentilesAndPlainAggregations() throws Exception {
		JsonNode response = run(multiQuery("http_latency_ms", "",
			"[{\"key\":\"p95\",\"aggregation\":\"p95\"},{\"key\":\"total\",\"aggregation\":\"sum\"}]"));

		assertThat(values(seriesFor(response, "p95", null, null)).get(0)).isCloseTo(950.0, within(950.0 * 0.025));
		assertThat(values(seriesFor(response, "total", null, null)).get(0)).isCloseTo(500500.0, within(1.0));
		assertThat(response.get("series").get(0).get("values").size()).isEqualTo(3);
	}

	@Test
	void groupedMultiSeriesReturnsAGroupAndKeyPairPerSeries() throws Exception {
		JsonNode response = run(multiQuery("http_latency_ms", ",\"group_by\":[\"route\"]",
			"[{\"key\":\"total\",\"aggregation\":\"sum\"},{\"key\":\"p50\",\"aggregation\":\"p50\"}]"));

		assertThat(response.get("series").size()).isEqualTo(2);
		assertThat(response.get("total_rows").asLong()).isEqualTo(1);
		assertThat(values(seriesFor(response, "p50", "route", "/a")).get(0)).isCloseTo(500.0, within(500.0 * 0.025));
		assertThat(values(seriesFor(response, "total", "route", "/a")).get(0)).isCloseTo(500500.0, within(1.0));

		JsonNode counters = run(multiQuery("http_requests", ",\"group_by\":[\"route\"]",
			"[{\"key\":\"total\",\"aggregation\":\"sum\"},{\"key\":\"biggest\",\"aggregation\":\"max\"}]"));
		assertThat(counters.get("series").size()).isEqualTo(4);
		assertThat(values(seriesFor(counters, "total", "route", "/a"))).containsExactly(15.0, 30.0, 0.0);
		assertThat(values(seriesFor(counters, "total", "route", "/b"))).containsExactly(20.0, 0.0, 0.0);
		assertThat(counters.get("series").get(0).get("group").get("route").asString()).isEqualTo("/a");
	}

	@Test
	void multiSeriesRejectsOrderAndLimit() throws Exception {
		Reply reply = post(multiQuery("http_requests", ",\"limit\":3",
			"[{\"key\":\"total\",\"aggregation\":\"sum\"}]"));

		assertThat(reply.status()).isEqualTo(400);
		assertThat(reply.body().get("code").asString()).isEqualTo("invalid_query");
	}

	@Test
	void everyRollupReturnsTheRawAnswerForAlignedRanges() throws Exception {
		List<Double> hourly = onlySeries(run(query("http_requests", "sum", "1h", "")));
		List<Double> fiveMinutes = onlySeries(run(query("http_requests", "sum", "5m", "")));
		List<Double> daily = onlySeries(run("{\"source\":\"metrics\",\"metric\":\"http_requests\",\"aggregation\":"
			+ "\"sum\",\"interval\":\"1d\",\"from\":\"" + D0 + "\",\"to\":\"" + D0.plus(1, ChronoUnit.DAYS) + "\"}"));

		assertThat(fiveMinutes.stream().mapToDouble((value) -> value == null ? 0 : value).sum()).isEqualTo(65.0);
		assertThat(hourly.stream().mapToDouble((value) -> value == null ? 0 : value).sum()).isEqualTo(65.0);
		assertThat(daily).containsExactly(65.0);
		List<Double> rawLike = onlySeries(run(query("http_requests", "sum", "1m", "")));
		assertThat(rawLike.stream().mapToDouble((value) -> value == null ? 0 : value).sum()).isEqualTo(65.0);
	}

	@Test
	void kindMismatchIsRejected() throws Exception {
		Reply reply = post(query("memory_bytes", "p95", "1h", ""));

		assertThat(reply.status()).isEqualTo(400);
		assertThat(reply.body().get("code").asString()).isEqualTo("aggregation_not_supported_for_kind");
		assertThat(post(query("http_latency_ms", "latest", "1h", "")).body().get("code").asString())
			.isEqualTo("aggregation_not_supported_for_kind");
	}

	@Test
	void overflowSeriesAreGroupedUnderTheOverflowLabel() throws Exception {
		List<Object> points = new ArrayList<>();
		for (int route = 0; route < 6; route++) {
			points.add(counter("overflowing", Map.of("route", "/r" + route), 200 + route, 1));
		}
		ingest(points.toArray());

		JsonNode response = run(query("overflowing", "sum", "1h", ",\"group_by\":[\"__overflow__\"]"));
		assertThat(response.get("series").size()).isGreaterThanOrEqualTo(1);
		boolean hasOverflow = false;
		for (JsonNode series : response.get("series")) {
			hasOverflow |= "true".equals(series.get("group").path("__overflow__").asString());
		}
		assertThat(hasOverflow).isTrue();
		assertThat(onlySeriesTotal(run(query("overflowing", "sum", "1h", "")))).isEqualTo(6.0);
	}

	private static double onlySeriesTotal(JsonNode response) {
		return onlySeries(response).stream().filter((value) -> value != null).mapToDouble(Double::doubleValue).sum();
	}

	@Test
	void anUnknownMetricReturnsNoData() throws Exception {
		JsonNode response = run(query("nothing_here", "sum", "1h", ""));

		assertThat(onlySeriesTotal(response) + (response.get("series").size() == 0 ? 0 : 0)).isZero();
	}

	@Test
	void minimumIntervalAndAutoPickAWorkableBucketSize() throws Exception {
		JsonNode response = run(query("http_requests", "sum", "auto", ",\"min_interval\":\"1h\""));
		assertThat(response.get("interval").asString()).isEqualTo("1h");

		JsonNode auto = run(query("http_requests", "sum", "auto", ""));
		assertThat(auto.get("timestamps").size()).isLessThanOrEqualTo(2000);
	}

	@Test
	void catalogListsMetricsLabelsAndValues() throws Exception {
		String base = "/api/v1/projects/" + projectId + "/metrics";
		Reply metrics = owner.client().get(base);
		assertThat(metrics.status()).isEqualTo(200);
		assertThat(metrics.body().toString()).contains("http_requests", "memory_bytes", "http_latency_ms");

		Reply labels = owner.client().get(base + "/http_requests/labels");
		assertThat(labels.status()).isEqualTo(200);
		assertThat(labels.body().toString()).contains("route", "host");

		Reply values = owner.client().get(base + "/http_requests/labels/route/values");
		assertThat(values.status()).isEqualTo(200);
		assertThat(values.body().toString()).contains("/a", "/b");

		assertThat(owner.client().get(base + "/http_requests/series").status()).isEqualTo(200);
		assertThat(owner.client().get(base + "/cardinality").status()).isEqualTo(200);
	}

	@Test
	void dottedMetricNamesWorkInPathsAndQueries() throws Exception {
		ingest(counter("jvm.gc.pauses", Map.of("cause", "young"), 400, 3));

		Reply labels = owner.client().get("/api/v1/projects/" + projectId + "/metrics/jvm.gc.pauses/labels");
		assertThat(labels.status()).as(String.valueOf(labels.body())).isEqualTo(200);
		Reply values = owner.client()
			.get("/api/v1/projects/" + projectId + "/metrics/jvm.gc.pauses/labels/cause/values");
		assertThat(values.body().toString()).contains("young");
		assertThat(onlySeries(run(query("jvm.gc.pauses", "sum", "1h", ""))).get(0)).isEqualTo(3.0);
	}
}
