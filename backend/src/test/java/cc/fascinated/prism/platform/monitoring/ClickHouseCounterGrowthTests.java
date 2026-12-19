package cc.fascinated.prism.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.analytics.query.service.QueryResults;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import cc.fascinated.prism.support.TestProperties;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The lifetime counters of ClickHouse become counter points with the growth since the previous sample, fed by a
 * scripted query runner so restarts can be simulated.
 */
class ClickHouseCounterGrowthTests {

	private static final Instant START = Instant.parse("2026-03-04T10:00:00Z");

	private final QueryRunner queryRunner = mock(QueryRunner.class);
	private final ClickHouseStatsCollector collector = new ClickHouseStatsCollector(queryRunner,
		TestProperties.monitoring(),
		TestProperties.clickHouse("http://localhost:8123", "default", "", "default", "prism_tiered"));
	private int step;

	private static Stream<Arguments> counterFamilies() {
		return Stream.of(
			Arguments.of("clickhouse_failed_inserts", InstanceQueries.SERVER_EVENTS, "FailedInsertQuery",
				50.0, 55.0, 2.0, 5.0, 1.0),
			Arguments.of("clickhouse_s3_read_requests", InstanceQueries.TIERED_STORAGE_EVENTS, "S3ReadRequestsCount",
				100.0, 130.0, 5.0, 20.0, 1.0),
			Arguments.of("clickhouse_cpu_percent", InstanceQueries.SERVER_EVENTS, "CpuTimeMs",
				5000.0, 5600.0, 100.0, 400.0, 100.0 / (1000.0 * Runtime.getRuntime().availableProcessors())));
	}

	@BeforeEach
	void noRowsByDefault() {
		when(queryRunner.run(anyString(), anyMap(), any())).thenReturn(QueryResults.nameValues(Map.of()));
	}

	private void totals(String sql, Map<String, Double> totals) {
		when(queryRunner.run(eq(sql), anyMap(), any())).thenReturn(QueryResults.nameValues(totals));
	}

	private MetricPoints sample() {
		MetricPoints points = new MetricPoints(START.plus(Duration.ofSeconds(30L * step)),
			START.plus(Duration.ofSeconds(30L * ++step)));
		collector.collect(points);
		return points;
	}

	private static ValidatedMetric point(MetricPoints points, String name) {
		return points.points().stream().filter((candidate) -> candidate.name().equals(name)).findFirst().orElse(null);
	}

	@Test
	void failedQueriesArePublishedAsCounterGrowthAndNothingForTheFirstSample() {
		totals(InstanceQueries.SERVER_EVENTS, Map.of("FailedInsertQuery", 4.0, "FailedSelectQuery", 10.0));
		MetricPoints first = sample();
		first.commit();
		totals(InstanceQueries.SERVER_EVENTS, Map.of("FailedInsertQuery", 7.0, "FailedSelectQuery", 10.0));
		MetricPoints second = sample();

		assertThat(point(first, "clickhouse_failed_inserts")).isNull();
		assertThat(point(second, "clickhouse_failed_inserts").kind()).isEqualTo(MetricKind.COUNTER);
		assertThat(point(second, "clickhouse_failed_inserts").value()).isEqualTo(3.0);
		assertThat(point(second, "clickhouse_failed_selects")).as("no growth, no point").isNull();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("counterFamilies")
	void growthIsPublishedAndARestartPublishesNothingThenRebases(String counterName, String sql, String key,
		double firstValue, double secondValue, double restartedValue, double laterValue, double scale) {
		totals(sql, Map.of(key, firstValue));
		MetricPoints first = sample();
		first.commit();
		totals(sql, Map.of(key, secondValue));
		MetricPoints second = sample();
		second.commit();
		totals(sql, Map.of(key, restartedValue));
		MetricPoints restarted = sample();
		restarted.commit();
		totals(sql, Map.of(key, laterValue));

		assertThat(point(first, counterName)).isNull();
		assertThat(point(second, counterName).kind()).isEqualTo(MetricKind.COUNTER);
		assertThat(point(second, counterName).value()).isCloseTo((secondValue - firstValue) * scale, within(1e-9));
		assertThat(point(restarted, counterName)).isNull();
		assertThat(point(sample(), counterName).value()).isCloseTo((laterValue - restartedValue) * scale, within(1e-9));
	}

	@Test
	void theBaselineOnlyAdvancesWhenTheBatchWasStored() {
		totals(InstanceQueries.SERVER_EVENTS, Map.of("FailedInsertQuery", 10.0));
		sample().commit();
		totals(InstanceQueries.SERVER_EVENTS, Map.of("FailedInsertQuery", 12.0));
		sample();
		collector.rollback();
		totals(InstanceQueries.SERVER_EVENTS, Map.of("FailedInsertQuery", 15.0));

		assertThat(point(sample(), "clickhouse_failed_inserts").value()).as("covers the lost batch").isEqualTo(5.0);
	}
}
