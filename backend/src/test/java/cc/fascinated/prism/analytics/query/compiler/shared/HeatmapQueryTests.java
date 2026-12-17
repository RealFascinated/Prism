package cc.fascinated.prism.analytics.query.compiler.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.query.dto.QueryFilter;
import cc.fascinated.prism.analytics.query.dto.QueryMetric;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.QueryCompilers;
import cc.fascinated.prism.support.TestProperties;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The distribution query behind a heatmap: it reads the stored histogram buckets, keeps the project and the label
 * filters in the SQL, and is bounded by the value column limit and the time bucket cap.
 */
class HeatmapQueryTests {

	private static final UUID PROJECT = UUID.fromString("11111111-2222-3333-4444-555555555555");
	private static final String FROM = "2026-03-01T00:00:00Z";
	private static final String TO = "2026-03-02T00:00:00Z";

	private final QueryCompiler compiler = QueryCompilers.create(TestProperties.query(Duration.ofDays(800)),
		TestProperties.ingest());

	private static QueryRequest request(String metric, String interval, Integer valueBuckets, String aggregation,
		List<String> groupBy, List<QueryFilter> filters, String from, String to) {
		return new QueryRequest(null, metric, aggregation, null, groupBy, filters, interval, from, to, null, null, null,
			null, null, "metrics", null, null, valueBuckets, null, null, null, null, null, null);
	}

	private CompiledQuery compile(String interval, Integer valueBuckets) {
		return compiler.compile(PROJECT, QuerySource.METRICS,
			request("http.latency", interval, valueBuckets, null, null, null, FROM, TO), MetricKind.HISTOGRAM);
	}

	@Test
	void sumsTheStoredBucketsPerTimeBucketAndSplitsTheRangeIntoValueColumns() {
		CompiledQuery compiled = compile("1h", 40);

		assertThat(compiled.distribution()).isTrue();
		assertThat(compiled.table()).isFalse();
		assertThat(compiled.multiSeries()).isFalse();
		assertThat(compiled.interval()).isEqualTo(QueryInterval.ONE_HOUR);
		assertThat(compiled.sql()).contains("FROM metric_buckets_1h").contains("sum(observations)")
			.contains("{valueBuckets:UInt32}").contains("project_id = {projectId:UUID}");
		assertThat(compiled.parameters()).containsEntry("projectId", PROJECT.toString())
			.containsEntry("metric", "http.latency").containsEntry("valueBuckets", 40);
		assertThat(compiled.sql()).doesNotContain("http.latency").doesNotContain(PROJECT.toString());
	}

	@Test
	void narrowBucketsReadTheRawTable() {
		assertThat(compile("1m", 20).sql()).contains("FROM metric_buckets\n").contains("sum(count)");
	}

	@Test
	void labelFiltersBecomeAFingerprintSubquery() {
		CompiledQuery compiled = compiler.compile(PROJECT, QuerySource.METRICS, request("http.latency", "1h", 20, null,
			null, List.of(new QueryFilter("route", "eq", "/a")), FROM, TO), MetricKind.HISTOGRAM);

		assertThat(compiled.sql()).contains("fingerprint IN (SELECT fingerprint FROM metric_series WHERE");
		assertThat(compiled.parameters()).containsValue("/a");
	}

	@Test
	void valueBucketsAreBounded() {
		assertThatThrownBy(() -> compile("1h", 1)).isInstanceOf(ApiException.class).hasMessageContaining("between 2 and 100");
		assertThatThrownBy(() -> compile("1h", 101)).isInstanceOf(ApiException.class)
			.hasMessageContaining("between 2 and 100");
	}

	@Test
	void theTimeBucketCapStillApplies() {
		assertThatThrownBy(() -> compiler.compile(PROJECT, QuerySource.METRICS,
			request("http.latency", "1m", 20, null, null, null, FROM, "2026-03-05T00:00:00Z"), MetricKind.HISTOGRAM))
			.isInstanceOf(ApiException.class).hasMessageContaining("2000 points");
	}

	@Test
	void conflictingFieldsAreRejected() {
		assertThatThrownBy(() -> compiler.compile(PROJECT, QuerySource.METRICS,
			request("http.latency", "1h", 20, "p95", null, null, FROM, TO), MetricKind.HISTOGRAM))
			.isInstanceOf(ApiException.class).hasMessageContaining("value_buckets cannot be used with");
		assertThatThrownBy(() -> compiler.compile(PROJECT, QuerySource.METRICS,
			request("http.latency", "1h", 20, null, List.of("route"), null, FROM, TO), MetricKind.HISTOGRAM))
			.isInstanceOf(ApiException.class).hasMessageContaining("group_by");
		QueryRequest withMetrics = new QueryRequest(null, "http.latency", null, null, null, null, "1h", FROM, TO, null,
			List.of(new QueryMetric("p", "p95", null, null)), null, null, null, "metrics", null, null, 20, null, null, null, null, null, null);
		assertThatThrownBy(() -> compiler.compile(PROJECT, QuerySource.METRICS, withMetrics, MetricKind.HISTOGRAM))
			.isInstanceOf(ApiException.class).hasMessageContaining("metrics");
	}

	@Test
	void onlyHistogramsHaveADistribution() {
		assertThatThrownBy(() -> compiler.compile(PROJECT, QuerySource.METRICS,
			request("memory", "1h", 20, null, null, null, FROM, TO), MetricKind.GAUGE))
			.isInstanceOf(ApiException.class).hasMessageContaining("histogram")
			.extracting((exception) -> ((ApiException) exception).getCode())
			.isEqualTo("aggregation_not_supported_for_kind");
	}

	@Test
	void otherSourcesRejectValueBuckets() {
		QueryRequest events = new QueryRequest("purchase", null, "count", null, null, null, "1h", FROM, TO, null, null,
			null, null, null, null, null, null, 20, null, null, null, null, null, null);
		assertThatThrownBy(() -> compiler.compile(PROJECT, events)).isInstanceOf(ApiException.class)
			.hasMessageContaining("value_buckets can only be used with source metrics");
		QueryRequest usage = new QueryRequest(null, null, "sum", "events", null, null, "1d", FROM, TO, null, null, null,
			null, null, "usage", null, null, 20, null, null, null, null, null, null);
		assertThatThrownBy(() -> compiler.compile(PROJECT, usage)).isInstanceOf(ApiException.class)
			.hasMessageContaining("value_buckets cannot be used with source usage");
	}
}
