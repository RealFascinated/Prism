package cc.fascinated.prism.platform.monitoring.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import cc.fascinated.prism.analytics.ingest.validation.metric.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.metric.ValidatedMetric;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.support.TestProperties;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/**
 * A figure that cannot be read is published as a failure counter, so it can be told from a figure that is zero.
 */
class MonitoringReadFailureTests {

	private static final Instant END = Instant.parse("2026-03-04T10:00:00Z");

	private static List<ValidatedMetric> failures(PointCollector collector) {
		MetricPoints points = new MetricPoints(END.minusSeconds(30), END);
		collector.collect(points);
		return points.points().stream().filter((point) -> point.name().equals(MetricPoints.READ_FAILURES)).toList();
	}

	@Test
	void everyFailedClickHouseReadIsACounterPointLabelledWithItsFigure() {
		QueryRunner queryRunner = mock(QueryRunner.class);
		when(queryRunner.run(any(), anyMap(), any())).thenThrow(new IllegalStateException("down"));
		ClickHouseStatsCollector collector = new ClickHouseStatsCollector(queryRunner, TestProperties.monitoring(),
			TestProperties.clickHouse("http://localhost:8123", "default", "", "default", ""));

		List<ValidatedMetric> failures = failures(collector);

		assertThat(failures).extracting(ValidatedMetric::kind).containsOnly(MetricKind.COUNTER);
		assertThat(failures).extracting((point) -> point.labels().get("figure")).doesNotContainNull();
		assertThat(failures).extracting(ValidatedMetric::value).containsOnly(1.0);
	}

	@Test
	void everyFailedPostgresReadIsACounterPointLabelledWithItsFigure() {
		NamedParameterJdbcTemplate jdbcTemplate = mock(NamedParameterJdbcTemplate.class);
		when(jdbcTemplate.queryForObject(any(String.class), anyMap(), ArgumentMatchers.<RowMapper<Object>>any()))
			.thenThrow(new DataAccessResourceFailureException("down"));

		List<ValidatedMetric> failures = failures(new PostgresStatsCollector(jdbcTemplate));

		assertThat(failures).extracting(ValidatedMetric::kind).containsOnly(MetricKind.COUNTER);
		assertThat(failures).extracting((point) -> point.labels().get("figure"))
			.containsExactlyInAnyOrder("postgres statistics", "job queue");
		assertThat(failures).extracting(ValidatedMetric::value).containsOnly(1.0);
	}
}
