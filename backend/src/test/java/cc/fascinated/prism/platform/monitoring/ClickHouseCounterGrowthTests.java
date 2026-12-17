package cc.fascinated.prism.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import cc.fascinated.prism.support.TestProperties;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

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

	private void totals(String sql, Map<String, Double> totals) {
		List<GenericRecord> rows = new ArrayList<>();
		totals.forEach((name, value) -> {
			GenericRecord row = mock(GenericRecord.class);
			when(row.getString("name")).thenReturn(name);
			when(row.getDouble("value")).thenReturn(value);
			rows.add(row);
		});
		when(queryRunner.run(eq(sql), anyMap(), any())).thenReturn(rows);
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

	@Test
	void aClickHouseRestartPublishesNothingAndRebasesTheCounters() {
		totals(InstanceQueries.SERVER_EVENTS, Map.of("FailedInsertQuery", 50.0));
		sample().commit();
		totals(InstanceQueries.SERVER_EVENTS, Map.of("FailedInsertQuery", 2.0));
		MetricPoints restarted = sample();
		restarted.commit();
		totals(InstanceQueries.SERVER_EVENTS, Map.of("FailedInsertQuery", 5.0));

		assertThat(point(restarted, "clickhouse_failed_inserts")).isNull();
		assertThat(point(sample(), "clickhouse_failed_inserts").value()).isEqualTo(3.0);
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

	@Test
	void tieredCounterGrowthIsCounterPointsAndRestartsAreSkipped() {
		totals(InstanceQueries.TIERED_STORAGE_EVENTS,
			Map.of("S3ReadRequestsCount", 100.0, "CachedReadBufferReadFromCacheBytes", 1000.0));
		MetricPoints first = sample();
		first.commit();
		totals(InstanceQueries.TIERED_STORAGE_EVENTS,
			Map.of("S3ReadRequestsCount", 130.0, "CachedReadBufferReadFromCacheBytes", 1500.0));
		MetricPoints second = sample();
		second.commit();
		totals(InstanceQueries.TIERED_STORAGE_EVENTS,
			Map.of("S3ReadRequestsCount", 5.0, "CachedReadBufferReadFromCacheBytes", 20.0));
		MetricPoints restarted = sample();

		assertThat(point(first, "clickhouse_s3_read_requests")).isNull();
		assertThat(point(second, "clickhouse_s3_read_requests").kind()).isEqualTo(MetricKind.COUNTER);
		assertThat(point(second, "clickhouse_s3_read_requests").value()).isEqualTo(30.0);
		assertThat(point(second, "clickhouse_cache_read_bytes").value()).isEqualTo(500.0);
		assertThat(point(restarted, "clickhouse_s3_read_requests")).isNull();
		assertThat(point(restarted, "clickhouse_cache_read_bytes")).isNull();
	}

	@Test
	void processCpuTimeIsCounterGrowthInMillisecondsAndARestartRebasesIt() {
		totals(InstanceQueries.SERVER_CPU_EVENTS, Map.of("CpuTimeMs", 5000.0));
		MetricPoints first = sample();
		first.commit();
		totals(InstanceQueries.SERVER_CPU_EVENTS, Map.of("CpuTimeMs", 5600.0));
		MetricPoints second = sample();
		second.commit();
		totals(InstanceQueries.SERVER_CPU_EVENTS, Map.of("CpuTimeMs", 100.0));
		MetricPoints restarted = sample();
		restarted.commit();
		totals(InstanceQueries.SERVER_CPU_EVENTS, Map.of("CpuTimeMs", 400.0));

		assertThat(point(first, "clickhouse_cpu_ms")).isNull();
		assertThat(point(second, "clickhouse_cpu_ms").kind()).isEqualTo(MetricKind.COUNTER);
		assertThat(point(second, "clickhouse_cpu_ms").value()).isEqualTo(600.0);
		assertThat(point(restarted, "clickhouse_cpu_ms")).isNull();
		assertThat(point(sample(), "clickhouse_cpu_ms").value()).isEqualTo(300.0);
	}
}
