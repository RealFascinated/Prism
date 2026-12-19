package cc.fascinated.prism.platform.monitoring;

import static cc.fascinated.prism.platform.monitoring.StatsPoints.collect;
import static cc.fascinated.prism.platform.monitoring.StatsPoints.value;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseMetrics;
import cc.fascinated.prism.analytics.clickhouse.migration.ClickHouseMigrator;
import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import cc.fascinated.prism.support.Await;
import cc.fascinated.prism.support.TestImages;
import com.clickhouse.client.api.Client;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import org.springframework.util.unit.DataSize;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.clickhouse.ClickHouseContainer;

/**
 * Checks the query-log window of the ClickHouse CPU figures against a ClickHouse container of its own. The window is
 * read from the real query log, so any other statement on a shared server would land in it; this class therefore runs
 * alone on its server and the only statements it counts are its own.
 */
class ClickHouseCpuWindowTests {

	private static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer(TestImages.CLICKHOUSE);
	private static Client client;
	private static QueryRunner queryRunner;
	private static MonitoringProperties monitoringProperties;
	private static ClickHouseProperties clickHouseProperties;

	@BeforeAll
	static void startIsolatedClickHouse() {
		CLICKHOUSE.start();
		client = new Client.Builder()
			.addEndpoint(CLICKHOUSE.getHttpUrl())
			.setUsername(CLICKHOUSE.getUsername())
			.setPassword(CLICKHOUSE.getPassword())
			.setDefaultDatabase(CLICKHOUSE.getDatabaseName())
			.build();
		new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN).migrate();

		clickHouseProperties = new ClickHouseProperties(CLICKHOUSE.getHttpUrl(), CLICKHOUSE.getUsername(),
			CLICKHOUSE.getPassword(), CLICKHOUSE.getDatabaseName(), 256, 16, Duration.ofSeconds(5),
			Duration.ofSeconds(30), Duration.ofSeconds(1), Duration.ofSeconds(60), Duration.ofSeconds(15),
			DataSize.ofMegabytes(10), "");
		QueryProperties queryProperties = new QueryProperties(Duration.ofDays(400), 2000, 720, 100, 50, 3, 10, 100,
			1_000_000L, Duration.ofSeconds(10), 2_147_483_648L, 1_000_000_000L, Duration.ofDays(7), 50, 100, 128,
			Duration.ofMillis(500), 20, Duration.ofDays(1825), 2700, Duration.ofDays(1825), 250000L, 90);
		monitoringProperties = new MonitoringProperties(Duration.ofSeconds(30), Duration.ofMinutes(5),
			new MonitoringProperties.Internal(true, 30));
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		queryRunner = new QueryRunner(queryProperties, client, new ClickHouseMetrics(registry),
			new SlowQueryRecorder(queryProperties, monitoringProperties, Clock.systemUTC(), registry));
	}

	@AfterAll
	static void stopIsolatedClickHouse() {
		client.close();
		CLICKHOUSE.stop();
	}

	@Test
	void aStatementThatFinishedJustBeforeASampleIsCountedByTheNextOneWithoutFlushingTheQueryLog() {
		ClickHouseStatsCollector clickHouseStats = new ClickHouseStatsCollector(queryRunner, monitoringProperties,
			clickHouseProperties);
		Instant now = Instant.now();
		collect(clickHouseStats, now.minusSeconds(20));
		String marker = "lag_" + UUID.randomUUID().toString().replace("-", "");
		queryRunner.run("SELECT sum(cityHash64(number)) /* " + marker + " */ FROM numbers(5000000)", Map.of(), Map.of());

		List<ValidatedMetric> sameWindow = collect(clickHouseStats, now.plusSeconds(1));
		Await.untilAsserted(() -> assertThat(client.queryAll("SELECT count() FROM system.query_log WHERE "
			+ "type = 'QueryFinish' AND query LIKE '%" + marker + "%'").getFirst().getLong(1)).isPositive());
		List<ValidatedMetric> nextWindow = collect(clickHouseStats, now.plusSeconds(31));

		assertThat(sameWindow).as("the window stops 15 seconds before the sample").filteredOn(
			(point) -> point.name().equals("clickhouse_query_cpu_percent")).isEmpty();
		assertThat(value(nextWindow, "clickhouse_query_cpu_percent")).isPositive();
	}
}
