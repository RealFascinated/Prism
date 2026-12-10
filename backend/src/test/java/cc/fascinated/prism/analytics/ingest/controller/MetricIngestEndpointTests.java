package cc.fascinated.prism.analytics.ingest.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.usage.service.UsageCounters;
import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@TestPropertySource(properties = {"prism.ingest.max-series-per-metric=3", "prism.ingest.max-series-per-project=5"})
class MetricIngestEndpointTests extends IntegrationTestBase {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private Client clickHouse;
	@Autowired
	private UsageCounters usageCounters;

	private record Response(int status, JsonNode body) {
	}

	private record Seeded(UUID projectId, String key) {
	}

	private Seeded seedProject() {
		UUID orgId = UUID.randomUUID();
		UUID projectId = UUID.randomUUID();
		jdbcTemplate.update("INSERT INTO orgs (id, slug, name) VALUES (?, ?, 'Org')", orgId, "org-" + orgId);
		jdbcTemplate.update("INSERT INTO projects (id, org_id, slug, name, retention_days) VALUES (?, ?, 'p', 'P', 30)",
			projectId, orgId);
		String key = "prism_" + UUID.randomUUID();
		jdbcTemplate.update("INSERT INTO api_keys (project_id, name, kind, key_prefix, key_hash, allowed_origins) "
			+ "VALUES (?, 'k', 'SECRET', 'prism_', ?, ?)", projectId, HashUtils.sha256(key), new String[0]);
		return new Seeded(projectId, key);
	}

	private Response post(Seeded seeded, UUID batchId, List<?> events, List<?> metrics) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("batch_id", batchId.toString());
		body.put("sent_at", Instant.now().toString());
		if (events != null) {
			body.put("events", events);
		}
		if (metrics != null) {
			body.put("metrics", metrics);
		}
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/ingest"))
			.header("Content-Type", "application/json").header("Authorization", "Bearer " + seeded.key())
			.POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body))).build();
		HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
		return new Response(response.statusCode(), MAPPER.readTree(response.body()));
	}

	private Response post(Seeded seeded, Object... metrics) throws Exception {
		return post(seeded, UUID.randomUUID(), null, java.util.Arrays.asList(metrics));
	}

	private static String name() {
		return "t_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
	}

	private static Map<String, Object> point(String name, String kind, Map<String, String> labels, Object value) {
		long end = System.currentTimeMillis();
		Map<String, Object> point = new LinkedHashMap<>();
		point.put("name", name);
		point.put("kind", kind);
		point.put("labels", labels);
		point.put("start", end - 10_000);
		point.put("end", end);
		if (value != null) {
			point.put(kind.equals("histogram") ? "histogram" : "value", value);
		}
		return point;
	}

	private static Map<String, Object> counter(String name, Map<String, String> labels, double value) {
		return point(name, "counter", labels, value);
	}

	private static Map<String, Object> histogram(long count, double sum, double min, double max, long zero,
		Map<String, Long> buckets) {
		Map<String, Object> histogram = new LinkedHashMap<>();
		histogram.put("count", count);
		histogram.put("sum", sum);
		histogram.put("min", min);
		histogram.put("max", max);
		histogram.put("zero", zero);
		histogram.put("buckets", buckets);
		return histogram;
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
		Seeded seeded = seedProject();
		String requests = name();
		String memory = name();
		String latency = name();
		Map<String, Object> histogramValue = histogram(4, 12, 0, 10, 1, Map.of("0", 2L, "117", 1L));

		Response response = post(seeded, UUID.randomUUID(), null, List.of(
			counter(requests, Map.of("route", "/a"), 7),
			point(memory, "gauge", Map.of(), -2.5),
			point(latency, "histogram", Map.of("route", "/a"), histogramValue)));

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
		assertThat(usageCounters.pending(seeded.projectId()).metrics()).isEqualTo(3);
	}

	@Test
	void labelOrderDoesNotCreateASecondSeries() throws Exception {
		Seeded seeded = seedProject();
		String metric = name();
		Map<String, String> forward = new LinkedHashMap<>();
		forward.put("a", "1");
		forward.put("b", "2");
		Map<String, String> backward = new LinkedHashMap<>();
		backward.put("b", "2");
		backward.put("a", "1");

		post(seeded, counter(metric, forward, 1));
		post(seeded, counter(metric, backward, 1));

		String project = "project_id = '" + seeded.projectId() + "'";
		assertThat(count("SELECT uniqExact(fingerprint) FROM metric_samples WHERE " + project)).isEqualTo(1);
		assertThat(count("SELECT count() FROM metric_samples WHERE " + project)).isEqualTo(2);
		assertThat(count("SELECT count() FROM metric_series FINAL WHERE " + project)).isEqualTo(1);
	}

	@Test
	void replayedBatchIsStoredOnce() throws Exception {
		Seeded seeded = seedProject();
		UUID batchId = UUID.randomUUID();
		List<Map<String, Object>> metrics = List.of(
			counter(name(), Map.of(), 1),
			point(name(), "histogram", Map.of(), histogram(1, 5, 5, 5, 0, Map.of("81", 1L))));

		post(seeded, batchId, null, metrics);
		post(seeded, batchId, null, metrics);

		String project = "project_id = '" + seeded.projectId() + "'";
		assertThat(count("SELECT count() FROM metric_samples WHERE " + project)).isEqualTo(2);
		assertThat(count("SELECT count() FROM metric_buckets WHERE " + project)).isEqualTo(1);
	}

	@Test
	void pointsOverThePerMetricLimitFoldIntoTheOverflowSeries() throws Exception {
		Seeded seeded = seedProject();
		String metric = name();
		Response first = post(seeded, counter(metric, Map.of("id", "a"), 1), counter(metric, Map.of("id", "b"), 1),
			counter(metric, Map.of("id", "c"), 1));
		Response second = post(seeded, counter(metric, Map.of("id", "d"), 5), counter(metric, Map.of("id", "e"), 7),
			counter(metric, Map.of("id", "a"), 1));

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
		Seeded seeded = seedProject();
		String metric = name();

		Response response = post(seeded, counter(metric, Map.of("id", "a"), 1), counter(metric, Map.of("id", "b"), 1),
			counter(metric, Map.of("id", "c"), 1), counter(metric, Map.of("id", "d"), 1));
		Response again = post(seeded, counter(metric, Map.of("id", "e"), 1), counter(metric, Map.of("id", "a"), 1));

		assertThat(response.body().get("overflowed_metrics").asInt()).isEqualTo(1);
		assertThat(again.body().get("overflowed_metrics").asInt()).isEqualTo(1);
		String project = "project_id = '" + seeded.projectId() + "' AND metric = '" + metric + "'";
		assertThat(count("SELECT count() FROM metric_series FINAL WHERE " + project
			+ " AND NOT mapContains(labels, '__overflow__')")).isEqualTo(3);
	}

	@Test
	void pointsOverThePerProjectLimitFoldIntoTheOverflowSeries() throws Exception {
		Seeded seeded = seedProject();
		String first = name();
		String second = name();

		Response response = post(seeded, counter(first, Map.of("id", "a"), 1), counter(first, Map.of("id", "b"), 1),
			counter(first, Map.of("id", "c"), 1), counter(second, Map.of("id", "a"), 1),
			counter(second, Map.of("id", "b"), 1), counter(second, Map.of("id", "c"), 1));

		assertThat(response.body().get("accepted_metrics").asInt()).isEqualTo(6);
		assertThat(response.body().get("overflowed_metrics").asInt()).isEqualTo(1);
		String project = "project_id = '" + seeded.projectId() + "'";
		assertThat(count("SELECT count() FROM metric_series FINAL WHERE " + project
			+ " AND NOT mapContains(labels, '__overflow__')")).isEqualTo(5);
		assertThat(count("SELECT sum(value) FROM metric_samples WHERE " + project)).isEqualTo(6);
	}

	@Test
	void everyInvalidPointIsRejectedWithItsCode() throws Exception {
		Seeded seeded = seedProject();
		String metric = name();
		Map<String, Object> badName = counter("1bad", Map.of(), 1);
		Map<String, Object> badKind = point(metric, "summary", Map.of(), 1.0);
		Map<String, Object> badLabelKey = counter(metric, Map.of("bad-key", "x"), 1);
		Map<String, Object> reservedLabelKey = counter(metric, Map.of("__overflow__", "true"), 1);
		Map<String, Object> longLabelValue = counter(metric, Map.of("k", "x".repeat(257)), 1);
		Map<String, Object> labelNotString = counter(metric, null, 1);
		labelNotString.put("labels", Map.of("k", 5));
		Map<String, String> manyLabels = new LinkedHashMap<>();
		for (int i = 0; i < 17; i++) {
			manyLabels.put("l" + i, "v");
		}
		Map<String, Object> reversedWindow = counter(metric, Map.of(), 1);
		reversedWindow.put("start", (long) reversedWindow.get("end"));
		Map<String, Object> longWindow = counter(metric, Map.of(), 1);
		longWindow.put("start", (long) longWindow.get("end") - 3_600_001);
		Map<String, Object> tooOld = counter(metric, Map.of(), 1);
		tooOld.put("end", System.currentTimeMillis() - 8L * 24 * 3_600_000);
		tooOld.put("start", (long) tooOld.get("end") - 1000);
		Map<String, Object> inTheFuture = counter(metric, Map.of(), 1);
		inTheFuture.put("end", System.currentTimeMillis() + 2L * 3_600_000);
		inTheFuture.put("start", (long) inTheFuture.get("end") - 1000);
		Map<String, Object> windowNotNumber = counter(metric, Map.of(), 1);
		windowNotNumber.put("end", "soon");
		Map<String, Object> negativeCounter = counter(metric, Map.of(), -1);
		Map<String, Object> missingValue = point(metric, "gauge", Map.of(), null);
		Map<String, Object> stringValue = point(metric, "gauge", Map.of(), "5");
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
		assertThat(rejectionOf(seeded, point(metric, "counter", manyLabels, 1.0))).isEqualTo("0:too_many_labels");
		assertThat(rejectionOf(seeded, reversedWindow)).isEqualTo("0:invalid_window");
		assertThat(rejectionOf(seeded, longWindow)).isEqualTo("0:invalid_window");
		assertThat(rejectionOf(seeded, tooOld)).isEqualTo("0:invalid_window");
		assertThat(rejectionOf(seeded, inTheFuture)).isEqualTo("0:invalid_window");
		assertThat(rejectionOf(seeded, windowNotNumber)).isEqualTo("0:invalid_window");
		assertThat(rejectionOf(seeded, negativeCounter)).isEqualTo("0:invalid_value");
		assertThat(rejectionOf(seeded, missingValue)).isEqualTo("0:invalid_value");
		assertThat(rejectionOf(seeded, stringValue)).isEqualTo("0:invalid_value");
		assertThat(rejectionOf(seeded, point(metric, "histogram", Map.of(), null))).isEqualTo("0:invalid_histogram");
		assertThat(rejectionOf(seeded, point(metric, "histogram", Map.of(), histogram(3, 1, 1, 1, 0, oneBucket))))
			.isEqualTo("0:invalid_histogram");
		assertThat(rejectionOf(seeded, point(metric, "histogram", Map.of(), histogram(0, 0, 0, 0, 0, Map.of()))))
			.isEqualTo("0:invalid_histogram");
		assertThat(rejectionOf(seeded, point(metric, "histogram", Map.of(), histogram(1, 1, 5, 1, 0, oneBucket))))
			.isEqualTo("0:invalid_histogram");
		assertThat(rejectionOf(seeded, point(metric, "histogram", Map.of(), histogram(1, 1, 1, 1, 0, Map.of("x", 1L)))))
			.isEqualTo("0:invalid_histogram");
		assertThat(rejectionOf(seeded, point(metric, "histogram", Map.of(), histogram(1, 1, 1, 1, 0, Map.of("01", 1L)))))
			.isEqualTo("0:invalid_histogram");
		assertThat(rejectionOf(seeded, point(metric, "histogram", Map.of(), histogram(513, 1, 1, 1, 0, tooManyBuckets))))
			.isEqualTo("0:too_many_buckets");
	}

	@Test
	void aSeriesCannotChangeKind() throws Exception {
		Seeded seeded = seedProject();
		String metric = name();
		post(seeded, counter(metric, Map.of("k", "v"), 1));

		Response response = post(seeded, point(metric, "gauge", Map.of("k", "v"), 3.0),
			point(metric, "gauge", Map.of("k", "other"), 3.0));

		assertThat(response.body().get("accepted_metrics").asInt()).isEqualTo(1);
		assertThat(codes(response.body().get("rejected_metrics"))).containsExactly("0:kind_conflict");
	}

	@Test
	void validAndInvalidPointsInOneBatchAreHandledSeparately() throws Exception {
		Seeded seeded = seedProject();
		String metric = name();

		Response response = post(seeded, counter(metric, Map.of(), 1), counter("1bad", Map.of(), 1),
			counter(metric, Map.of(), 2));

		assertThat(response.body().get("accepted_metrics").asInt()).isEqualTo(2);
		assertThat(codes(response.body().get("rejected_metrics"))).containsExactly("1:invalid_metric_name");
		assertThat(count("SELECT sum(value) FROM metric_samples WHERE project_id = '" + seeded.projectId() + "'"))
			.isEqualTo(3);
	}

	@Test
	void eventsAndMetricsShareTheBatchLimitAndMetricsAloneAreEnough() throws Exception {
		Seeded seeded = seedProject();
		List<Map<String, Object>> events = new ArrayList<>();
		for (int i = 0; i < 300; i++) {
			events.add(Map.of("event_name", "e"));
		}
		List<Map<String, Object>> metrics = new ArrayList<>();
		for (int i = 0; i < 201; i++) {
			metrics.add(counter(name(), Map.of(), 1));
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
	void rawTablesExpireAfterTheConfiguredRetention() {
		for (String table : List.of("metric_samples", "metric_buckets")) {
			assertThat(query("SELECT create_table_query FROM system.tables WHERE database = currentDatabase() "
				+ "AND name = '" + table + "'").get(0).getString("create_table_query"))
				.contains("TTL timestamp + toIntervalDay(14)");
		}
		assertThat(query("SELECT create_table_query FROM system.tables WHERE database = currentDatabase() "
			+ "AND name = 'metric_series'").get(0).getString("create_table_query"))
			.contains("TTL last_seen + toIntervalDay(14)");
	}
}
