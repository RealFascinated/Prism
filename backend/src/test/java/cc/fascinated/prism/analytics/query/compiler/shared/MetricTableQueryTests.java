package cc.fascinated.prism.analytics.query.compiler.shared;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.query.dto.QueryMetric;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.support.QueryCompilers;
import cc.fascinated.prism.support.TestProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/**
 * Which tables a metrics table query reads: the widest rollup the range aligns to, otherwise the raw tables with the
 * exact bounds.
 */
class MetricTableQueryTests {

	private static final UUID PROJECT = UUID.fromString("11111111-2222-3333-4444-555555555555");

	private final QueryCompiler compiler = QueryCompilers.create(TestProperties.query(Duration.ofDays(800)),
		TestProperties.ingest());

	private CompiledQuery compile(String from, String to) {
		QueryRequest request = new QueryRequest(null, "http.requests", null, null, null, null, null, from, to, null,
			List.of(new QueryMetric("total", "sum", null, null)), null, null, null, "metrics", null, null, null, null, null, null, null, null);
		return QueryCompilers.compile(compiler, PROJECT, request);
	}

	private static long epoch(String instant) {
		return Instant.parse(instant).getEpochSecond();
	}

	@Test
	void anUnalignedRangeInsideRawRetentionReadsTheRawTablesExactly() {
		CompiledQuery compiled = compile("2026-03-01T00:00:30Z", "2026-03-02T00:00:00Z");

		assertThat(compiled.sql()).contains("FROM metric_samples\n");
		assertThat(compiled.fromEpoch()).isEqualTo(epoch("2026-03-01T00:00:30Z"));
		assertThat(compiled.toEpoch()).isEqualTo(epoch("2026-03-02T00:00:00Z"));
	}

	@Test
	void anAlignedRangeReadsTheWidestRollup() {
		assertThat(compile("2026-02-27T00:00:00Z", "2026-03-01T00:00:00Z").sql()).contains("FROM metric_samples_1d\n");
		assertThat(compile("2026-02-27T01:00:00Z", "2026-03-01T00:00:00Z").sql()).contains("FROM metric_samples_1h\n");
		assertThat(compile("2026-02-27T01:05:00Z", "2026-03-01T00:00:00Z").sql()).contains("FROM metric_samples_5m\n");
	}

	@Test
	void anUnalignedRangeReadsTheRawTablesWhateverItsAge() {
		CompiledQuery compiled = compile("2025-01-10T10:07:30Z", "2025-01-12T11:20:10Z");

		assertThat(compiled.sql()).contains("FROM metric_samples\n");
		assertThat(compiled.fromEpoch()).isEqualTo(epoch("2025-01-10T10:07:30Z"));
		assertThat(compiled.toEpoch()).isEqualTo(epoch("2025-01-12T11:20:10Z"));
	}

	@Test
	void anAlignedRangeKeepsItsExactBoundsOnTheWidestRollup() {
		CompiledQuery compiled = compile("2025-01-10T10:00:00Z", "2025-01-12T12:00:00Z");

		assertThat(compiled.sql()).contains("FROM metric_samples_1h\n");
		assertThat(compiled.fromEpoch()).isEqualTo(epoch("2025-01-10T10:00:00Z"));
		assertThat(compiled.toEpoch()).isEqualTo(epoch("2025-01-12T12:00:00Z"));
	}

	@Test
	@Disabled("bug: D07")
	void regressionFractionalTableBoundsCannotSelectAnHourlyRollup() {
		CompiledQuery compiled = compile("2026-03-01T00:00:00.250Z", "2026-03-01T00:59:59.750Z");

		assertThat(compiled.sql()).contains("FROM metric_samples\n");
	}

	private CompiledQuery compileSeries(List<String> groupBy, QueryMetric... metrics) {
		QueryRequest request = new QueryRequest(null, "http.latency", null, null, groupBy, null, "1h",
			"2026-03-01T00:00:00Z", "2026-03-02T00:00:00Z", null, List.of(metrics), null, null, null, "metrics", null,
			null, null, null, null, null, null, null);
		return QueryCompilers.compile(compiler, PROJECT, request);
	}

	@Test
	void aMixedMultiSeriesJoinsTheSampleAndPercentileSubqueriesOnTheBucket() {
		CompiledQuery compiled = compileSeries(null, new QueryMetric("total", "sum", null, null),
			new QueryMetric("p95", "p95", null, null), new QueryMetric("mean", "avg", null, null));

		assertThat(compiled.multiSeries()).isTrue();
		assertThat(compiled.metricKeys()).containsExactly("total", "p95", "mean");
		assertThat(compiled.sql()).startsWith("SELECT bucket, m0, m1, m2\nFROM (\nSELECT intDiv(")
			.contains(") AS samples FULL OUTER JOIN (\nSELECT bucket, quantileExactWeighted(0.95)")
			.contains(") AS percentiles USING (bucket)")
			.endsWith("USING (bucket)\nORDER BY bucket")
			.contains("project_id = {projectId:UUID} AND metric = {metric:String}");
	}

	@Test
	void aGroupedMultiSeriesJoinsOnTheGroupsAndRanksByTheFirstMetric() {
		CompiledQuery compiled = compileSeries(List.of("route"), new QueryMetric("p95", "p95", null, null),
			new QueryMetric("total", "sum", null, null));

		assertThat(compiled.sql()).startsWith("SELECT group0, point.1 AS bucket, point.2 AS m0, point.3 AS m1, total_groups")
			.contains("max(m0) AS rank_value")
			.contains("USING (bucket, group0)")
			.contains("groupArray((bucket, m0, m1))");
		assertThat(compiled.parameters()).containsEntry("projectId", PROJECT.toString());
	}

	@Test
	void aSingleKindMultiSeriesNeedsNoJoin() {
		assertThat(compileSeries(null, new QueryMetric("a", "p50", null, null), new QueryMetric("b", "p99", null, null))
			.sql()).doesNotContain("JOIN");
		assertThat(compileSeries(null, new QueryMetric("a", "sum", null, null), new QueryMetric("b", "max", null, null))
			.sql()).doesNotContain("JOIN");
	}

	private CompiledQuery compileRateSeries(String interval) {
		QueryRequest request = new QueryRequest(null, "http.requests", "rate", null, null, null, interval,
			"2026-03-01T00:00:00Z", "2026-03-01T06:00:00Z", null, null, null, null, null, "metrics", "1s", null, null, null, null, null, null, null);
		return QueryCompilers.compile(compiler, PROJECT, request);
	}

	@Test
	void aRateDividesByTheSecondsThePointsCoverNotTheTimeElapsedInTheBucket() {
		String rawRate = "(sum(value) * 1 / greatest(0.001, sum(duration_ms) / 1000 / greatest(1, uniqExact(fingerprint))))";
		String rollupRate = "(sum(value_sum) * 1 / greatest(0.001, sum(window_seconds) / greatest(1, uniqExact(fingerprint))))";

		assertThat(compileRateSeries("30s").sql()).contains(rawRate).doesNotContain("now()");
		assertThat(compileRateSeries("5m").sql()).contains(rollupRate).doesNotContain("now()");
		assertThat(compileRateSeries("1h").sql()).contains(rollupRate).doesNotContain("now()");
	}

	@Test
	void aTableRateDividesByTheSecondsThePointsCoverToo() {
		QueryRequest request = new QueryRequest(null, "http.requests", null, null, null, null, null,
			"2026-03-01T00:00:30Z", "2026-03-02T00:00:00Z", null, List.of(new QueryMetric("rate", "rate", null, "1m")),
			null, null, null, "metrics", null, null, null, null, null, null, null, null);

		assertThat(QueryCompilers.compile(compiler, PROJECT, request).sql())
			.contains("(sum(value) * 60 / greatest(0.001, sum(duration_ms) / 1000 / greatest(1, uniqExact(fingerprint))))")
			.doesNotContain("now()");
	}
}
