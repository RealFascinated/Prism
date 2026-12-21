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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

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
			List.of(new QueryMetric("total", "sum", null, null)), null, null, null, "metrics", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		return QueryCompilers.compile(compiler, PROJECT, request);
	}

	private static long epoch(String instant) {
		return Instant.parse(instant).getEpochSecond();
	}

	@ParameterizedTest
	@CsvSource({
		"2026-03-01T00:00:30Z,2026-03-02T00:00:00Z,metric_samples",
		"2025-01-10T10:07:30Z,2025-01-12T11:20:10Z,metric_samples",
		"2025-01-10T10:00:00Z,2025-01-12T12:00:00Z,metric_samples_1h"
	})
	void theTableAndExactBoundsFollowTheRangeAlignment(String from, String to, String expectedTable) {
		CompiledQuery compiled = compile(from, to);

		assertThat(compiled.sql()).contains("FROM " + expectedTable + "\n");
		assertThat(compiled.fromEpoch()).isEqualTo(epoch(from));
		assertThat(compiled.toEpoch()).isEqualTo(epoch(to));
	}

	@Test
	void anAlignedRangeReadsTheWidestRollup() {
		assertThat(compile("2026-02-27T00:00:00Z", "2026-03-01T00:00:00Z").sql()).contains("FROM metric_samples_1d\n");
		assertThat(compile("2026-02-27T01:00:00Z", "2026-03-01T00:00:00Z").sql()).contains("FROM metric_samples_1h\n");
		assertThat(compile("2026-02-27T01:05:00Z", "2026-03-01T00:00:00Z").sql()).contains("FROM metric_samples_5m\n");
	}

	@Test
	void regressionFractionalTableBoundsCannotSelectAnHourlyRollup() {
		CompiledQuery compiled = compile("2026-03-01T00:00:00.250Z", "2026-03-01T00:59:59.750Z");

		assertThat(compiled.sql()).contains("FROM metric_samples\n");
	}

	private CompiledQuery compileRateSeries(String interval) {
		QueryRequest request = new QueryRequest(null, "http.requests", "rate", null, null, null, interval,
			"2026-03-01T00:00:00Z", "2026-03-01T06:00:00Z", null, null, null, null, null, "metrics", "1s", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		return QueryCompilers.compile(compiler, PROJECT, request);
	}

	@Test
	void aRateDividesByTheSecondsThePointsCoverNotTheTimeElapsedInTheBucket() {
		String rawRate = "(sum(value) * 1 / greatest(0.001, sum(duration_ms) / 1000 / greatest(1, uniqExact(fingerprint))))";
		String rollupRate = "(sum(value_sum) * 1 / greatest(0.001, sum(window_seconds) / greatest(1, uniqExact(fingerprint))))";

		assertThat(compileRateSeries("30s").sql()).contains(rawRate).doesNotContain("now()");
		assertThat(compileRateSeries("5m").sql()).contains(rollupRate).doesNotContain("now()");
		assertThat(compileRateSeries("1h").sql()).contains(rollupRate).doesNotContain("now()");

		QueryRequest tableRate = new QueryRequest(null, "http.requests", null, null, null, null, null,
			"2026-03-01T00:00:30Z", "2026-03-02T00:00:00Z", null, List.of(new QueryMetric("rate", "rate", null, "1m")),
			null, null, null, "metrics", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
		assertThat(QueryCompilers.compile(compiler, PROJECT, tableRate).sql())
			.contains("(sum(value) * 60 / greatest(0.001, sum(duration_ms) / 1000 / greatest(1, uniqExact(fingerprint))))")
			.doesNotContain("now()");
	}
}
