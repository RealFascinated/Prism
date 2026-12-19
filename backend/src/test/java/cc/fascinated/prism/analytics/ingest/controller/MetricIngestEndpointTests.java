package cc.fascinated.prism.analytics.ingest.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IngestClient;
import cc.fascinated.prism.support.IngestClient.Response;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.MetricFixtures;
import cc.fascinated.prism.support.ProjectFixtures;
import cc.fascinated.prism.support.ProjectFixtures.Seeded;
import cc.fascinated.prism.support.SharedClickHouse;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;

@TestPropertySource(properties = {"prism.ingest.max-series-per-metric=3", "prism.ingest.max-series-per-project=5"})
class MetricIngestEndpointTests extends IntegrationTestBase {

	@Autowired
	private Client clickHouse;

	private Response post(Seeded seeded, UUID batchId, List<?> events, List<?> metrics) throws Exception {
		return new IngestClient(port).post(seeded.key(), MetricFixtures.batch(batchId, events, metrics));
	}

	private Response postUnflushed(Seeded seeded, UUID batchId, List<?> metrics) throws Exception {
		return new IngestClient(port).sendUnflushed("POST", seeded.key(),
			MetricFixtures.batch(batchId, null, metrics).getBytes(StandardCharsets.UTF_8));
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

	/**
	 * Single points the endpoint must reject, each with the code it must carry.
	 *
	 * @return the point and the rejection code
	 */
	static Stream<Arguments> invalidPoints() {
		Instant end = Instant.now();
		String metric = name();
		Map<String, Object> reversedWindow = MetricFixtures.counter(metric, Map.of(), end, 1);
		reversedWindow.put("start", (long) reversedWindow.get("end"));
		Map<String, Object> tooOld = MetricFixtures.counter(metric, Map.of(), end, 1);
		tooOld.put("end", System.currentTimeMillis() - 8L * 24 * 3_600_000);
		tooOld.put("start", (long) tooOld.get("end") - 1000);
		Map<String, String> manyLabels = new LinkedHashMap<>();
		for (int index = 0; index < 17; index++) {
			manyLabels.put("l" + index, "v");
		}
		Map<String, Long> oneBucket = Map.of("0", 1L);
		Map<String, Long> tooManyBuckets = new LinkedHashMap<>();
		for (int index = 0; index < 513; index++) {
			tooManyBuckets.put(Integer.toString(index), 1L);
		}
		return Stream.of(
			Arguments.of(MetricFixtures.counter("1bad", Map.of(), end, 1), "invalid_metric_name"),
			Arguments.of(MetricFixtures.point(metric, "summary", Map.of(), end, 1.0), "invalid_metric_kind"),
			Arguments.of(MetricFixtures.counter(metric, Map.of("bad-key", "x"), end, 1), "invalid_label"),
			Arguments.of(MetricFixtures.counter(metric, Map.of("__overflow__", "true"), end, 1), "invalid_label"),
			Arguments.of(MetricFixtures.counter(metric, manyLabels, end, 1.0), "too_many_labels"),
			Arguments.of(reversedWindow, "invalid_window"),
			Arguments.of(tooOld, "invalid_window"),
			Arguments.of(MetricFixtures.counter(metric, Map.of(), end, -1), "invalid_value"),
			Arguments.of(MetricFixtures.point(metric, "gauge", Map.of(), end, "5"), "invalid_value"),
			Arguments.of(MetricFixtures.histogram(metric, Map.of(), end,
				MetricFixtures.histogramValue(3, 1, 1, 1, 0, oneBucket)), "invalid_histogram"),
			Arguments.of(MetricFixtures.histogram(metric, Map.of(), end,
				MetricFixtures.histogramValue(513, 1, 1, 1, 0, tooManyBuckets)), "too_many_buckets")
		);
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
		assertThat(response.body().get("accepted_metrics").asInt()).isEqualTo(3);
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

		postUnflushed(seeded, batchId, metrics);
		postUnflushed(seeded, batchId, metrics);
		post(seeded, batchId, null, metrics);
		post(seeded, batchId, null, metrics);

		String project = "project_id = '" + seeded.projectId() + "'";
		assertThat(count("SELECT count() FROM metric_samples WHERE " + project)).isEqualTo(2);
		assertThat(count("SELECT count() FROM metric_buckets WHERE " + project)).isEqualTo(1);
	}

	@Test
	void metricPointsAreAcknowledgedBeforeTheyAreWritten() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		Response response = postUnflushed(seeded, UUID.randomUUID(),
			List.of(MetricFixtures.counter(name(), Map.of(), Instant.now(), 1)));
		String project = "project_id = '" + seeded.projectId() + "'";

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body().get("accepted_metrics").asInt()).isEqualTo(1);
		assertThat(count("SELECT count() FROM metric_samples WHERE " + project)).isZero();

		SharedClickHouse.flushAsyncInserts();

		assertThat(count("SELECT count() FROM metric_samples WHERE " + project)).isEqualTo(1);
	}

	@Test
	void overflowFoldsIntoTheOverflowSeries() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String metric = name();
		String other = name();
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

		// The project limit of 5 counts only the three series of the first metric plus two more.
		Response third = post(seeded, MetricFixtures.counter(other, Map.of("id", "a"), end, 1),
			MetricFixtures.counter(other, Map.of("id", "b"), end, 1),
			MetricFixtures.counter(other, Map.of("id", "c"), end, 1));
		assertThat(third.body().get("accepted_metrics").asInt()).isEqualTo(3);
		assertThat(third.body().get("overflowed_metrics").asInt()).isEqualTo(1);
		assertThat(count("SELECT count() FROM metric_series FINAL WHERE project_id = '" + seeded.projectId()
			+ "' AND NOT mapContains(labels, '__overflow__')")).isEqualTo(5);
	}

	@ParameterizedTest
	@MethodSource("invalidPoints")
	void invalidPointsAreRejectedWithTheirCode(Map<String, Object> point, String expectedCode) throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		assertThat(rejectionOf(seeded, point)).isEqualTo("0:" + expectedCode);
	}

	@Test
	void aMetricCannotChangeKindEvenOnANewLabelSet() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String metric = name();
		Instant end = Instant.now();
		post(seeded, MetricFixtures.counter(metric, Map.of("k", "v"), end, 1));

		Response response = post(seeded, MetricFixtures.point(metric, "gauge", Map.of("k", "v"), end, 3.0),
			MetricFixtures.point(metric, "gauge", Map.of("k", "other"), end, 3.0));

		assertThat(response.body().get("accepted_metrics").asInt()).isZero();
		assertThat(codes(response.body().get("rejected_metrics"))).containsExactly("0:kind_conflict", "1:kind_conflict");
	}

	@Test
	void regressionGaugeMsptMigrationLetsAHistogramRegisterAndTouchesNothingElse() throws Exception {
		Seeded gaugeProject = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		Seeded histogramProject = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		String unrelated = name();
		Instant end = Instant.now();
		Map<String, Object> histogramPoint = MetricFixtures.histogram("minecraft.mspt", Map.of(), end,
			MetricFixtures.histogramValue(3, 90, 10, 50, 0, Map.of("10", 1L, "20", 2L)));
		post(gaugeProject, MetricFixtures.gauge("minecraft.mspt", Map.of("server", "a"), end, 40),
			MetricFixtures.gauge(unrelated, Map.of(), end, 1));
		post(histogramProject, histogramPoint);
		assertThat(post(gaugeProject, histogramPoint).body().get("accepted_metrics").asInt()).isZero();

		List<String> sampleTables = List.of("metric_samples", "metric_samples_5m", "metric_samples_1h",
			"metric_samples_1d");
		List<String> bucketTables = List.of("metric_buckets", "metric_buckets_5m", "metric_buckets_1h",
			"metric_buckets_1d");
		String gaugeScope = "project_id = '" + gaugeProject.projectId() + "' AND metric = 'minecraft.mspt'";
		String histogramScope = "project_id = '" + histogramProject.projectId() + "' AND metric = 'minecraft.mspt'";
		for (String table : sampleTables) {
			assertThat(count("SELECT count() FROM " + table + " WHERE " + gaugeScope)).as(table).isPositive();
		}
		for (String table : bucketTables) {
			assertThat(count("SELECT count() FROM " + table + " WHERE " + histogramScope)).as(table).isPositive();
		}

		for (int version = 80; version <= 88; version++) {
			clickHouse.execute(migrationSql("clickhouse", version)).join();
		}
		jdbcTemplate.execute(migrationSql("postgres", 30));
		jdbcTemplate.execute(migrationSql("postgres", 30));

		assertThat(count("SELECT count() FROM metric_series WHERE " + gaugeScope)).isZero();
		for (String table : sampleTables) {
			assertThat(count("SELECT count() FROM " + table + " WHERE " + gaugeScope)).as(table).isZero();
			assertThat(count("SELECT count() FROM " + table + " WHERE project_id = '" + gaugeProject.projectId()
				+ "' AND metric = '" + unrelated + "'")).as(table).isPositive();
		}
		assertThat(count("SELECT count() FROM metric_series WHERE " + histogramScope)).isPositive();
		for (String table : bucketTables) {
			assertThat(count("SELECT count() FROM " + table + " WHERE " + histogramScope)).as(table).isPositive();
		}
		Response afterMigration = post(gaugeProject, histogramPoint);
		assertThat(afterMigration.body().get("accepted_metrics").asInt()).isEqualTo(1);
		assertThat(afterMigration.body().get("rejected_metrics")).isEmpty();
	}

	private static String migrationSql(String database, int version) {
		try {
			ClassPathResource directory = new ClassPathResource("db/migration/" + database + "/");
			String prefix = "V" + version + "__";
			for (var resource : new org.springframework.core.io.support.PathMatchingResourcePatternResolver()
				.getResources(directory.getPath() + prefix + "*.sql")) {
				return resource.getContentAsString(StandardCharsets.UTF_8);
			}
			throw new IllegalStateException("No " + database + " migration V" + version);
		} catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
	}

	@Test
	void eventsAndMetricsShareTheBatchLimitAndMetricsAloneAreEnough() throws Exception {
		Seeded seeded = ProjectFixtures.seedProjectWithKey(jdbcTemplate);
		Instant end = Instant.now();
		List<Map<String, Object>> events = new ArrayList<>();
		for (int index = 0; index < 300; index++) {
			events.add(Map.of("event_name", "e"));
		}
		List<Map<String, Object>> metrics = new ArrayList<>();
		for (int index = 0; index < 201; index++) {
			metrics.add(MetricFixtures.counter(name(), Map.of(), end, 1));
		}

		Response tooMany = post(seeded, UUID.randomUUID(), events, metrics);
		Response metricsOnly = post(seeded, UUID.randomUUID(), null, metrics.subList(0, 200));

		assertThat(tooMany.status()).isEqualTo(400);
		assertThat(tooMany.body().get("code").asString()).isEqualTo("invalid_batch");
		assertThat(metricsOnly.status()).isEqualTo(200);
		assertThat(metricsOnly.body().get("accepted_metrics").asInt()).isEqualTo(200);
	}
}
