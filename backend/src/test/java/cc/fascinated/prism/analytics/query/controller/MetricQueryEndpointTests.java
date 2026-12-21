package cc.fascinated.prism.analytics.query.controller;

import static cc.fascinated.prism.support.TestJson.values;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MetricFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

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

	private static final Instant D0 = Instant.now().truncatedTo(ChronoUnit.DAYS).minus(2, ChronoUnit.DAYS);

	private Account owner;
	private UUID projectId;
	private String ingestKey;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		projectId = ProjectFixtures.createProject(owner, orgId, "web");
		ingestKey = ProjectFixtures.secretKey(jdbcTemplate, projectId);

		ingest(MetricFixtures.counter("http_requests", Map.of("route", "/a", "host", "h1"), D0.plusSeconds(300), 10),
			MetricFixtures.counter("http_requests", Map.of("route", "/a", "host", "h2"), D0.plusSeconds(330), 5),
			MetricFixtures.counter("http_requests", Map.of("route", "/b", "host", "h1"), D0.plusSeconds(600), 20),
			MetricFixtures.counter("http_requests", Map.of("route", "/a", "host", "h1"), D0.plusSeconds(3700), 30),
			MetricFixtures.gauge("memory_bytes", Map.of(), D0.plusSeconds(100), 100),
			MetricFixtures.gauge("memory_bytes", Map.of(), D0.plusSeconds(900), 300),
			MetricFixtures.gauge("memory_bytes", Map.of(), D0.plusSeconds(3700), 50));
		List<Object> latencies = new ArrayList<>();
		Map<String, Long> buckets = new LinkedHashMap<>();
		for (int value = 1; value <= 1000; value++) {
			buckets.merge(String.valueOf((int) Math.ceil(Math.log(value) / Math.log(1.02))), 1L, Long::sum);
		}
		latencies.add(MetricFixtures.histogram("http_latency_ms", Map.of("route", "/a"), D0.plusSeconds(1200),
			MetricFixtures.histogramValue(1000, 500_500, 1, 1000, 0, buckets)));
		ingest(latencies.toArray());
	}

	private void ingest(Object... points) throws Exception {
		IngestClient.Response response = new IngestClient(port)
			.post(ingestKey, MetricFixtures.batch(Arrays.asList(points)));
		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("accepted_metrics").asInt()).isEqualTo(points.length);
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
	void counterSumMergesGroupsAndFilters() throws Exception {
		assertThat(onlySeries(run(query("http_requests", "sum", "1h", "")))).containsExactly(35.0, 30.0, 0.0);

		JsonNode grouped = run(query("http_requests", "sum", "1h", ",\"group_by\":[\"route\"]"));
		assertThat(values(seriesOf(grouped, "route", "/a"))).containsExactly(15.0, 30.0, 0.0);
		assertThat(values(seriesOf(grouped, "route", "/b"))).containsExactly(20.0, 0.0, 0.0);

		String filter = ",\"filters\":[{\"property\":\"host\",\"op\":\"eq\",\"value\":\"h2\"}]";
		assertThat(onlySeries(run(query("http_requests", "sum", "1h", filter)))).containsExactly(5.0, 0.0, 0.0);
	}

	@Test
	void counterRateIsTheIncreaseOverTheSecondsThePointsCover() throws Exception {
		List<Double> rates = onlySeries(run(query("http_requests", "rate", "1h", ",\"per\":\"1s\"")));

		assertThat(rates.get(0)).isCloseTo(35.0 / 10, within(1e-9));
		assertThat(rates.get(1)).isCloseTo(30.0 / 10, within(1e-9));
		List<Double> perMinute = onlySeries(run(query("http_requests", "rate", "1h", ",\"per\":\"1m\"")));
		assertThat(perMinute.get(0)).isCloseTo(35.0 * 6, within(1e-9));
	}

	private void ingestPartialHour() throws Exception {
		List<Object> points = new ArrayList<>();
		for (int window = 1; window <= 5; window++) {
			Instant end = D0.plusSeconds(7200 + window * 30L);
			Map<String, Object> counter = MetricFixtures.counter("partial_requests", Map.of(), end, 10);
			counter.put("start", end.toEpochMilli() - 30_000);
			points.add(counter);
			Map<String, Object> latency = MetricFixtures.histogram("partial_latency_ms", Map.of(), end,
				MetricFixtures.histogramValue(6, 60, 10, 10, 0, Map.of("117", 6L)));
			latency.put("start", end.toEpochMilli() - 30_000);
			points.add(latency);
		}
		ingest(points.toArray());
	}

	@Test
	void rateOfAPartialLastBucketCoversOnlyTheWindowsThatReported() throws Exception {
		ingestPartialHour();

		List<Double> counter = onlySeries(run(query("partial_requests", "rate", "1h", ",\"per\":\"1s\"")));
		List<Double> histogram = onlySeries(run(query("partial_latency_ms", "rate", "1h", ",\"per\":\"1m\"")));

		assertThat(counter.get(2)).isCloseTo(50.0 / 150, within(1e-9));
		assertThat(histogram.get(2)).isCloseTo(30.0 / 150 * 60, within(1e-9));
		List<Double> fromRollup = onlySeries(run(query("partial_requests", "rate", "5m", ",\"per\":\"1s\"")));
		assertThat(fromRollup.get(24)).isCloseTo(50.0 / 150, within(1e-9));
		List<Double> fromRaw = onlySeries(run(query("partial_requests", "rate", "30s", ",\"per\":\"1s\"")));
		assertThat(fromRaw.get(241)).isCloseTo(10.0 / 30, within(1e-9));
	}

	@Test
	void wholeRangeRateDividesByTheSecondsThePointsCover() throws Exception {
		ingestPartialHour();

		JsonNode response = run("{\"source\":\"metrics\",\"metric\":\"partial_requests\",\"from\":\"" + D0
			+ "\",\"to\":\"" + D0.plus(3, ChronoUnit.HOURS)
			+ "\",\"metrics\":[{\"key\":\"rate\",\"aggregation\":\"rate\",\"per\":\"1s\"}]}");

		assertThat(response.get("rows").get(0).get(0).asDouble()).isCloseTo(50.0 / 150, within(1e-9));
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
		for (Map.Entry<String, Double> percentile : Map.of("p50", 500.0, "p95", 950.0).entrySet()) {
			double actual = onlySeries(run(query("http_latency_ms", percentile.getKey(), "1h", ""))).get(0);
			assertThat(actual).as(percentile.getKey()).isCloseTo(percentile.getValue(),
				within(percentile.getValue() * 0.025));
		}
	}

	@Test
	void tableJoinsSampleAndPercentileColumnsPerGroup() throws Exception {
		String window = "\"from\":\"" + D0 + "\",\"to\":\"" + D0.plus(3, ChronoUnit.HOURS) + "\"";

		JsonNode grouped = run("{\"source\":\"metrics\",\"metric\":\"http_latency_ms\",\"group_by\":[\"route\"],"
			+ window + ",\"metrics\":[{\"key\":\"max\",\"aggregation\":\"max\"},"
			+ "{\"key\":\"p95\",\"aggregation\":\"p95\"}]}");
		assertThat(grouped.get("rows").size()).isEqualTo(1);
		assertThat(grouped.get("rows").get(0).get(0).asString()).isEqualTo("/a");
		assertThat(grouped.get("rows").get(0).get(1).asDouble()).isCloseTo(1000.0, within(1000.0 * 0.05));
		assertThat(grouped.get("rows").get(0).get(2).asDouble()).isCloseTo(950.0, within(950.0 * 0.025));
	}

	@Test
	void regressionGroupedHistogramUsesZeroAndNonzeroPointsWithinExactBounds() throws Exception {
		String metric = "edge_latency_ms";
		Map<String, String> labels = Map.of("route", "/edge");
		for (int minute : List.of(0, 2, 62, 63, 64, 122, 124)) {
			Map<String, Object> histogram = switch (minute) {
				case 2 -> MetricFixtures.histogramValue(1, 5, 5, 5, 0, Map.of("82", 1L));
				case 62, 63, 64 -> MetricFixtures.histogramValue(1, 0, 0, 0, 1, Map.of());
				case 122 -> MetricFixtures.histogramValue(1, 10, 10, 10, 0, Map.of("117", 1L));
				default -> MetricFixtures.histogramValue(1, 100, 100, 100, 0, Map.of("233", 1L));
			};
			ingest(MetricFixtures.histogram(metric, labels, D0.plus(minute, ChronoUnit.MINUTES), histogram));
		}

		JsonNode result = run("{\"source\":\"metrics\",\"metric\":\"" + metric
			+ "\",\"group_by\":[\"route\"],\"from\":\"" + D0.plusSeconds(60)
			+ "\",\"to\":\"" + D0.plusSeconds(124 * 60L)
			+ "\",\"metrics\":[{\"key\":\"p50\",\"aggregation\":\"p50\"},"
			+ "{\"key\":\"p95\",\"aggregation\":\"p95\"}]}");

		assertThat(result.get("rows").get(0).get(1).asDouble()).isZero();
		assertThat(result.get("rows").get(0).get(2).asDouble()).isCloseTo(10.0, within(0.25));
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
	void heatmapSplitsTheValueRangeIntoColumnsPerTimeBucket() throws Exception {
		JsonNode response = run("{\"source\":\"metrics\",\"metric\":\"http_latency_ms\",\"value_buckets\":20,"
			+ "\"interval\":\"1h\",\"from\":\"" + D0 + "\",\"to\":\"" + D0.plus(3, ChronoUnit.HOURS) + "\"}");

		JsonNode bounds = response.get("value_bounds");
		assertThat(response.get("timestamps").size()).isEqualTo(3);
		assertThat(bounds.get(0).asDouble()).isLessThanOrEqualTo(1.0);
		assertThat(bounds.get(bounds.size() - 1).asDouble()).isGreaterThanOrEqualTo(1000.0);
		long total = 0;
		for (JsonNode cell : response.get("cells")) {
			assertThat(cell.get(0).asInt()).isZero();
			assertThat(cell.get(1).asInt()).isBetween(0, bounds.size() - 2);
			total += cell.get(2).asLong();
		}
		assertThat(total).isEqualTo(1000);
		assertThat(response.has("series")).isFalse();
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
			points.add(MetricFixtures.counter("overflowing", Map.of("route", "/r" + route), D0.plusSeconds(200 + route),
				1));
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
	}

	@Test
	void dottedMetricNamesWorkInPathsAndQueries() throws Exception {
		ingest(MetricFixtures.counter("jvm.gc.pauses", Map.of("cause", "young"), D0.plusSeconds(400), 3));

		Reply labels = owner.client().get("/api/v1/projects/" + projectId + "/metrics/jvm.gc.pauses/labels");
		assertThat(labels.status()).as(String.valueOf(labels.body())).isEqualTo(200);
		Reply values = owner.client()
			.get("/api/v1/projects/" + projectId + "/metrics/jvm.gc.pauses/labels/cause/values");
		assertThat(values.body().toString()).contains("young");
		assertThat(onlySeries(run(query("jvm.gc.pauses", "sum", "1h", ""))).get(0)).isEqualTo(3.0);
	}

	@Test
	void regressionHeatmapOfOnlyZeroObservationsHasAColumnForThem() throws Exception {
		ingest(MetricFixtures.histogram("idle_ms", Map.of(), D0.plusSeconds(60),
			MetricFixtures.histogramValue(7, 0, 0, 0, 7, Map.of())));

		JsonNode response = run("{\"source\":\"metrics\",\"metric\":\"idle_ms\",\"value_buckets\":20,"
			+ "\"interval\":\"1h\",\"from\":\"" + D0 + "\",\"to\":\"" + D0.plus(3, ChronoUnit.HOURS) + "\"}");

		assertThat(response.get("value_bounds").toString()).isEqualTo("[0.0,1.0]");
		assertThat(response.get("cells").toString()).isEqualTo("[[0,0,7]]");
	}

	@Test
	void differenceReadsThePreviousDayBaselineAndLeavesMissingDaysEmpty() throws Exception {
		Instant before = D0.minus(1, ChronoUnit.DAYS);
		ingest(
			MetricFixtures.gauge("disk_used", Map.of("world", "overworld"), before.plusSeconds(100), 100),
			MetricFixtures.gauge("disk_used", Map.of("world", "overworld"), D0.plusSeconds(100), 130),
			MetricFixtures.gauge("disk_used", Map.of("world", "overworld"),
				D0.plus(1, ChronoUnit.DAYS).plusSeconds(100), 90),
			MetricFixtures.gauge("disk_used", Map.of("world", "nether"), before.plusSeconds(100), 110),
			MetricFixtures.gauge("disk_used", Map.of("world", "nether"), D0.plusSeconds(100), 110),
			MetricFixtures.gauge("disk_used", Map.of("world", "end"), D0.plusSeconds(100), 50),
			MetricFixtures.gauge("disk_used", Map.of("world", "end"),
				D0.plus(1, ChronoUnit.DAYS).plusSeconds(100), 70));

		JsonNode response = run("{\"source\":\"metrics\",\"metric\":\"disk_used\",\"aggregation\":\"latest\","
			+ "\"interval\":\"1d\",\"difference\":true,\"group_by\":[\"world\"],\"from\":\"" + D0
			+ "\",\"to\":\"" + D0.plus(2, ChronoUnit.DAYS) + "\"}");

		assertThat(Instant.parse(response.get("from").asString())).isEqualTo(D0);
		assertThat(Instant.parse(response.get("to").asString())).isEqualTo(D0.plus(2, ChronoUnit.DAYS));
		assertThat(response.get("timestamps").size()).isEqualTo(2);
		assertThat(Instant.ofEpochSecond(response.get("timestamps").get(0).asLong())).isEqualTo(D0);
		assertThat(values(seriesOf(response, "world", "overworld"))).containsExactly(30.0, -40.0);
		assertThat(values(seriesOf(response, "world", "nether"))).containsExactly(0.0, null);
		assertThat(values(seriesOf(response, "world", "end"))).containsExactly(null, 20.0);
	}

	@Test
	void differenceRejectsOtherSourcesAndShapes() throws Exception {
		String window = "\"from\":\"" + D0 + "\",\"to\":\"" + D0.plus(3, ChronoUnit.HOURS) + "\"";
		Reply table = post("{\"source\":\"metrics\",\"metric\":\"memory_bytes\",\"difference\":true,\"metrics\":["
			+ "{\"key\":\"value\",\"aggregation\":\"latest\"}]," + window + "}");
		Reply previous = post(query("memory_bytes", "latest", "1h", ",\"difference\":true,\"previous_period\":true"));
		Reply events = post("{\"source\":\"events\",\"event_name\":\"player.join\",\"aggregation\":\"count\","
			+ "\"interval\":\"1h\",\"difference\":true," + window + "}");

		assertThat(table.status()).isEqualTo(400);
		assertThat(table.body().get("code").asString()).isEqualTo("invalid_query");
		assertThat(table.body().get("detail").asString()).contains("difference cannot be used with metrics");
		assertThat(previous.status()).isEqualTo(400);
		assertThat(previous.body().get("code").asString()).isEqualTo("invalid_query");
		assertThat(previous.body().get("detail").asString()).contains("difference cannot be used with previous_period");
		assertThat(events.status()).isEqualTo(400);
		assertThat(events.body().get("code").asString()).isEqualTo("invalid_query");
		assertThat(events.body().get("detail").asString()).contains("difference is only available with source metrics");
	}
}
