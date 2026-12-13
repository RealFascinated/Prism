package cc.fascinated.prism.analytics.ingest.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.usage.service.UsageFlushService;
import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IngestClient.Response;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MetricFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.ProjectFixtures.Seeded;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

@TestPropertySource(properties = {"prism.ingest.max-series-per-metric=3", "prism.ingest.max-series-per-project=5"})
class MetricIngestEndpointTests extends IntegrationTestBase {

	@Autowired
	private Client clickHouse;
	@Autowired
	private UsageFlushService usageFlushService;

	private Response post(Seeded seeded, UUID batchId, List<?> events, List<?> metrics) throws Exception {
		return new IngestClient(port).post(seeded.key(), MetricFixtures.batch(batchId, events, metrics));
	}

	private Response post(Seeded seeded, Object... metrics) throws Exception {
		return post(seeded, UUID.randomUUID(), null, Arrays.asList(metrics));
	}

	private static String name() {
		return "t_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
	}

	private List<GenericRecord> query(String sql) {
		return clickHouse.queryAll(sql);
	}

	private long count(String sql) {
		return query(sql).get(0).getLong(1);
	}

	private static List<String> codes(JsonNode rejected) {
		List<String> codes = new ArrayList<>();
		for (JsonNode item : rejected) {
			codes.add(item.get("index").asInt() + ":" + item.get("code").asString());
		}
		return codes;
	}

	private String rejectionOf(Seeded seeded, Map<String, Object> point) throws Exception {
		Response response = post(seeded, point);
		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("accepted_metrics").asInt()).isZero();
		return codes(response.body().get("rejected_metrics")).get(0);
	}

	@Test
	void counterGaugeAndHistogramAreStored() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String requests = name();
		String memory = name();
		String latency = name();
		Instant end = Instant.now();
		Map<String, Object> latencyHistogram = MetricFixtures.histogramValue(4, 12, 0, 10, 1,
			Map.of("0", 2L, "117", 1L));

		Response response = post(seeded, UUID.randomUUID(), null, List.of(
			MetricFixtures.counter(requests, Map.of("route", "/a"), end, 7),
			MetricFixtures.gauge(memory, Map.of(), end, -2.5),
			MetricFixtures.histogram(latency, Map.of("route", "/a"), end, latencyHistogram)));

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("accepted").asInt()).isZero();
		assertThat(response.body().get("accepted_metrics").asInt()).isEqualTo(3);
		assertThat(response.body().get("overflowed_metrics").asInt()).isZero();
		assertThat(response.body().get("rejected_metrics").size()).isZero();
		String project = "project_id = '" + seeded.projectId() + "'";
		assertThat(count("SELECT count() FROM metric_series FINAL WHERE " + project)).isEqualTo(3);
		GenericRecord counterRow = query("SELECT value, count, zero_count, min, max, duration_ms FROM metric_samples "
			+ "WHERE " + project + " AND metric = '" + requests + "'").get(0);
		assertThat(counterRow.getDouble("value")).isEqualTo(7);
		assertThat(counterRow.getLong("count")).isEqualTo(1);
		assertThat(counterRow.getDouble("min")).isEqualTo(7);
		assertThat(counterRow.getLong("duration_ms")).isEqualTo(10_000);
		assertThat(query("SELECT value FROM metric_samples WHERE " + project + " AND metric = '" + memory + "'")
			.get(0).getDouble("value")).isEqualTo(-2.5);
		GenericRecord histogramRow = query("SELECT value, count, zero_count, min, max FROM metric_samples WHERE "
			+ project + " AND metric = '" + latency + "'").get(0);
		assertThat(histogramRow.getDouble("value")).isEqualTo(12);
		assertThat(histogramRow.getLong("count")).isEqualTo(4);
		assertThat(histogramRow.getLong("zero_count")).isEqualTo(1);
		assertThat(histogramRow.getDouble("max")).isEqualTo(10);
		List<GenericRecord> buckets = query("SELECT idx, sum(count) AS total FROM metric_buckets WHERE " + project
			+ " AND metric = '" + latency + "' GROUP BY idx ORDER BY idx");
		assertThat(buckets).hasSize(2);
		assertThat(buckets.get(0).getInteger("idx")).isZero();
		assertThat(buckets.get(0).getLong("total")).isEqualTo(2);
		assertThat(buckets.get(1).getInteger("idx")).isEqualTo(117);
		assertThat(query("SELECT kind, labels['route'] AS route FROM metric_series FINAL WHERE " + project
			+ " AND metric = '" + latency + "'").get(0).getString("route")).isEqualTo("/a");
		usageFlushService.flush();
		assertThat(jdbcTemplate.queryForObject("SELECT COALESCE(SUM(metrics), 0) FROM project_usage WHERE project_id = ?",
			Long.class, seeded.projectId())).isEqualTo(3);
	}

	@Test
	void labelOrderDoesNotCreateASecondSeries() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String metric = name();
		Instant end = Instant.now();
		Map<String, String> forward = new LinkedHashMap<>();
		forward.put("a", "1");
		forward.put("b", "2");
		Map<String, String> backward = new LinkedHashMap<>();
		backward.put("b", "2");
		backward.put("a", "1");

		post(seeded, MetricFixtures.counter(metric, forward, end, 1));
		post(seeded, MetricFixtures.counter(metric, backward, end, 1));

		String project = "project_id = '" + seeded.projectId() + "'";
		assertThat(count("SELECT uniqExact(fingerprint) FROM metric_samples WHERE " + project)).isEqualTo(1);
		assertThat(count("SELECT count() FROM metric_samples WHERE " + project)).isEqualTo(2);
		assertThat(count("SELECT count() FROM metric_series FINAL WHERE " + project)).isEqualTo(1);
	}

	@Test
	void replayedBatchIsStoredOnce() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		UUID batchId = UUID.randomUUID();
		Instant end = Instant.now();
		List<Map<String, Object>> metrics = List.of(
			MetricFixtures.counter(name(), Map.of(), end, 1),
			MetricFixtures.histogram(name(), Map.of(), end,
				MetricFixtures.histogramValue(1, 5, 5, 5, 0, Map.of("81", 1L))));

		post(seeded, batchId, null, metrics);
		post(seeded, batchId, null, metrics);

		String project = "project_id = '" + seeded.projectId() + "'";
		assertThat(count("SELECT count() FROM metric_samples WHERE " + project)).isEqualTo(2);
		assertThat(count("SELECT count() FROM metric_buckets WHERE " + project)).isEqualTo(1);
	}

	@Test
	void pointsOverThePerMetricLimitFoldIntoTheOverflowSeries() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String metric = name();
		Instant end = Instant.now();
		Response first = post(seeded, MetricFixtures.counter(metric, Map.of("id", "a"), end, 1),
			MetricFixtures.counter(metric, Map.of("id", "b"), end, 1),
			MetricFixtures.counter(metric, Map.of("id", "c"), end, 1));
		Response second = post(seeded, MetricFixtures.counter(metric, Map.of("id", "d"), end, 5),
			MetricFixtures.counter(metric, Map.of("id", "e"), end, 7),
			MetricFixtures.counter(metric, Map.of("id", "a"), end, 1));

		assertThat(first.body().get("overflowed_metrics").asInt()).isZero();
		assertThat(second.body().get("accepted_metrics").asInt()).isEqualTo(3);
		assertThat(second.body().get("overflowed_metrics").asInt()).isEqualTo(2);
		String project = "project_id = '" + seeded.projectId() + "' AND metric = '" + metric + "'";
		assertThat(count("SELECT count() FROM metric_series FINAL WHERE " + project
			+ " AND NOT mapContains(labels, '__overflow__')")).isEqualTo(3);
		assertThat(count("SELECT count() FROM metric_series FINAL WHERE " + project
			+ " AND labels['__overflow__'] = 'true'")).isEqualTo(1);
		assertThat(count("SELECT sum(value) FROM metric_samples WHERE " + project)).isEqualTo(16);
		assertThat(count("SELECT sum(value) FROM metric_samples WHERE " + project + " AND fingerprint = "
			+ "(SELECT fingerprint FROM metric_series FINAL WHERE " + project
			+ " AND labels['__overflow__'] = 'true')")).isEqualTo(12);
	}

	@Test
	void overflowWithinOneBatchAndTheOverflowSeriesNeverCountsTowardTheLimit() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String metric = name();
		Instant end = Instant.now();

		Response response = post(seeded, MetricFixtures.counter(metric, Map.of("id", "a"), end, 1),
			MetricFixtures.counter(metric, Map.of("id", "b"), end, 1),
			MetricFixtures.counter(metric, Map.of("id", "c"), end, 1),
			MetricFixtures.counter(metric, Map.of("id", "d"), end, 1));
		Response again = post(seeded, MetricFixtures.counter(metric, Map.of("id", "e"), end, 1),
			MetricFixtures.counter(metric, Map.of("id", "a"), end, 1));

		assertThat(response.body().get("overflowed_metrics").asInt()).isEqualTo(1);
		assertThat(again.body().get("overflowed_metrics").asInt()).isEqualTo(1);
		String project = "project_id = '" + seeded.projectId() + "' AND metric = '" + metric + "'";
		assertThat(count("SELECT count() FROM metric_series FINAL WHERE " + project
			+ " AND NOT mapContains(labels, '__overflow__')")).isEqualTo(3);
	}

	@Test
	void pointsOverThePerProjectLimitFoldIntoTheOverflowSeries() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String first = name();
		String second = name();
		Instant end = Instant.now();

		Response response = post(seeded, MetricFixtures.counter(first, Map.of("id", "a"), end, 1),
			MetricFixtures.counter(first, Map.of("id", "b"), end, 1),
			MetricFixtures.counter(first, Map.of("id", "c"), end, 1),
			MetricFixtures.counter(second, Map.of("id", "a"), end, 1),
			MetricFixtures.counter(second, Map.of("id", "b"), end, 1),
			MetricFixtures.counter(second, Map.of("id", "c"), end, 1));

		assertThat(response.body().get("accepted_metrics").asInt()).isEqualTo(6);
		assertThat(response.body().get("overflowed_metrics").asInt()).isEqualTo(1);
		String project = "project_id = '" + seeded.projectId() + "'";
		assertThat(count("SELECT count() FROM metric_series FINAL WHERE " + project
			+ " AND NOT mapContains(labels, '__overflow__')")).isEqualTo(5);
		assertThat(count("SELECT sum(value) FROM metric_samples WHERE " + project)).isEqualTo(6);
	}

	@Test
	void everyInvalidPointIsRejectedWithItsCode() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String metric = name();
		Instant end = Instant.now();
		Map<String, Object> badName = MetricFixtures.counter("1bad", Map.of(), end, 1);
		Map<String, Object> badKind = MetricFixtures.point(metric, "summary", Map.of(), end, 1.0);
		Map<String, Object> badLabelKey = MetricFixtures.counter(metric, Map.of("bad-key", "x"), end, 1);
		Map<String, Object> reservedLabelKey = MetricFixtures.counter(metric, Map.of("__overflow__", "true"), end, 1);
		Map<String, Object> longLabelValue = MetricFixtures.counter(metric, Map.of("k", "x".repeat(257)), end, 1);
		Map<String, Object> labelNotString = MetricFixtures.counter(metric, null, end, 1);
		labelNotString.put("labels", Map.of("k", 5));
		Map<String, String> manyLabels = new LinkedHashMap<>();
		for (int i = 0; i < 17; i++) {
			manyLabels.put("l" + i, "v");
		}
		Map<String, Object> reversedWindow = MetricFixtures.counter(metric, Map.of(), end, 1);
		reversedWindow.put("start", (long) reversedWindow.get("end"));
		Map<String, Object> longWindow = MetricFixtures.counter(metric, Map.of(), end, 1);
		longWindow.put("start", (long) longWindow.get("end") - 3_600_001);
		Map<String, Object> tooOld = MetricFixtures.counter(metric, Map.of(), end, 1);
		tooOld.put("end", System.currentTimeMillis() - 8L * 24 * 3_600_000);
		tooOld.put("start", (long) tooOld.get("end") - 1000);
		Map<String, Object> inTheFuture = MetricFixtures.counter(metric, Map.of(), end, 1);
		inTheFuture.put("end", System.currentTimeMillis() + 2L * 3_600_000);
		inTheFuture.put("start", (long) inTheFuture.get("end") - 1000);
		Map<String, Object> windowNotNumber = MetricFixtures.counter(metric, Map.of(), end, 1);
		windowNotNumber.put("end", "soon");
		Map<String, Object> negativeCounter = MetricFixtures.counter(metric, Map.of(), end, -1);
		Map<String, Object> missingValue = MetricFixtures.point(metric, "gauge", Map.of(), end);
		Map<String, Object> stringValue = MetricFixtures.point(metric, "gauge", Map.of(), end, "5");
		Map<String, Long> oneBucket = Map.of("0", 1L);
		Map<String, Long> tooManyBuckets = new LinkedHashMap<>();
		for (int i = 0; i < 513; i++) {
			tooManyBuckets.put(Integer.toString(i), 1L);
		}

		assertThat(post(seeded, UUID.randomUUID(), null, List.of("not an object")).body()
			.get("rejected_metrics").get(0).get("code").asString()).isEqualTo("invalid_metric");
		assertThat(rejectionOf(seeded, badName)).isEqualTo("0:invalid_metric_name");
		assertThat(rejectionOf(seeded, badKind)).isEqualTo("0:invalid_metric_kind");
		assertThat(rejectionOf(seeded, badLabelKey)).isEqualTo("0:invalid_label");
		assertThat(rejectionOf(seeded, reservedLabelKey)).isEqualTo("0:invalid_label");
		assertThat(rejectionOf(seeded, longLabelValue)).isEqualTo("0:invalid_label");
		assertThat(rejectionOf(seeded, labelNotString)).isEqualTo("0:invalid_label");
		assertThat(rejectionOf(seeded, MetricFixtures.counter(metric, manyLabels, end, 1.0))).isEqualTo("0:too_many_labels");
		assertThat(rejectionOf(seeded, reversedWindow)).isEqualTo("0:invalid_window");
		assertThat(rejectionOf(seeded, longWindow)).isEqualTo("0:invalid_window");
		assertThat(rejectionOf(seeded, tooOld)).isEqualTo("0:invalid_window");
		assertThat(rejectionOf(seeded, inTheFuture)).isEqualTo("0:invalid_window");
		assertThat(rejectionOf(seeded, windowNotNumber)).isEqualTo("0:invalid_window");
		assertThat(rejectionOf(seeded, negativeCounter)).isEqualTo("0:invalid_value");
		assertThat(rejectionOf(seeded, missingValue)).isEqualTo("0:invalid_value");
		assertThat(rejectionOf(seeded, stringValue)).isEqualTo("0:invalid_value");
		assertThat(rejectionOf(seeded, MetricFixtures.point(metric, "histogram", Map.of(), end)))
			.isEqualTo("0:invalid_histogram");
		assertThat(rejectionOf(seeded, MetricFixtures.histogram(metric, Map.of(), end,
			MetricFixtures.histogramValue(3, 1, 1, 1, 0, oneBucket)))).isEqualTo("0:invalid_histogram");
		assertThat(rejectionOf(seeded, MetricFixtures.histogram(metric, Map.of(), end,
			MetricFixtures.histogramValue(0, 0, 0, 0, 0, Map.of())))).isEqualTo("0:invalid_histogram");
		assertThat(rejectionOf(seeded, MetricFixtures.histogram(metric, Map.of(), end,
			MetricFixtures.histogramValue(1, 1, 5, 1, 0, oneBucket)))).isEqualTo("0:invalid_histogram");
		assertThat(rejectionOf(seeded, MetricFixtures.histogram(metric, Map.of(), end,
			MetricFixtures.histogramValue(1, 1, 1, 1, 0, Map.of("x", 1L))))).isEqualTo("0:invalid_histogram");
		assertThat(rejectionOf(seeded, MetricFixtures.histogram(metric, Map.of(), end,
			MetricFixtures.histogramValue(1, 1, 1, 1, 0, Map.of("01", 1L))))).isEqualTo("0:invalid_histogram");
		assertThat(rejectionOf(seeded, MetricFixtures.histogram(metric, Map.of(), end,
			MetricFixtures.histogramValue(513, 1, 1, 1, 0, tooManyBuckets)))).isEqualTo("0:too_many_buckets");
	}

	@Test
	void aSeriesCannotChangeKind() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String metric = name();
		Instant end = Instant.now();
		post(seeded, MetricFixtures.counter(metric, Map.of("k", "v"), end, 1));

		Response response = post(seeded, MetricFixtures.point(metric, "gauge", Map.of("k", "v"), end, 3.0),
			MetricFixtures.point(metric, "gauge", Map.of("k", "other"), end, 3.0));

		assertThat(response.body().get("accepted_metrics").asInt()).isEqualTo(1);
		assertThat(codes(response.body().get("rejected_metrics"))).containsExactly("0:kind_conflict");
	}

	@Test
	void validAndInvalidPointsInOneBatchAreHandledSeparately() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String metric = name();
		Instant end = Instant.now();

		Response response = post(seeded, MetricFixtures.counter(metric, Map.of(), end, 1),
			MetricFixtures.counter("1bad", Map.of(), end, 1), MetricFixtures.counter(metric, Map.of(), end, 2));

		assertThat(response.body().get("accepted_metrics").asInt()).isEqualTo(2);
		assertThat(codes(response.body().get("rejected_metrics"))).containsExactly("1:invalid_metric_name");
		assertThat(count("SELECT sum(value) FROM metric_samples WHERE project_id = '" + seeded.projectId() + "'"))
			.isEqualTo(3);
	}

	@Test
	void eventsAndMetricsShareTheBatchLimitAndMetricsAloneAreEnough() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		Instant end = Instant.now();
		List<Map<String, Object>> events = new ArrayList<>();
		for (int i = 0; i < 300; i++) {
			events.add(Map.of("event_name", "e"));
		}
		List<Map<String, Object>> metrics = new ArrayList<>();
		for (int i = 0; i < 201; i++) {
			metrics.add(MetricFixtures.counter(name(), Map.of(), end, 1));
		}

		Response tooMany = post(seeded, UUID.randomUUID(), events, metrics);
		Response metricsOnly = post(seeded, UUID.randomUUID(), null, metrics.subList(0, 200));
		Response emptyEventsArray = post(seeded, UUID.randomUUID(), List.of(), metrics.subList(0, 3));
		Response both = post(seeded, UUID.randomUUID(), events, metrics.subList(0, 200));
		Response empty = post(seeded, UUID.randomUUID(), List.of(), List.of());
		Response metricsNotArray = post(seeded, UUID.randomUUID(), null, null);

		assertThat(tooMany.status()).isEqualTo(400);
		assertThat(tooMany.body().get("code").asString()).isEqualTo("invalid_batch");
		assertThat(metricsOnly.status()).isEqualTo(200);
		assertThat(metricsOnly.body().get("accepted_metrics").asInt()).isEqualTo(200);
		assertThat(emptyEventsArray.status()).isEqualTo(200);
		assertThat(emptyEventsArray.body().get("accepted_metrics").asInt()).isEqualTo(3);
		assertThat(both.status()).isEqualTo(200);
		assertThat(both.body().get("accepted").asInt()).isEqualTo(300);
		assertThat(both.body().get("accepted_metrics").asInt()).isEqualTo(200);
		assertThat(empty.status()).isEqualTo(400);
		assertThat(metricsNotArray.status()).isEqualTo(400);
	}

	@Test
	void metricTablesKeepTheirDataForever() {
		for (String table : List.of("metric_samples", "metric_buckets", "metric_series")) {
			assertThat(query("SELECT create_table_query FROM system.tables WHERE database = currentDatabase() "
				+ "AND name = '" + table + "'").get(0).getString("create_table_query")).doesNotContain("TTL");
		}
	}
}
