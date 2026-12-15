package cc.fascinated.prism.platform.monitoring;

import static cc.fascinated.prism.platform.monitoring.StatsPoints.collect;
import static cc.fascinated.prism.platform.monitoring.StatsPoints.names;
import static cc.fascinated.prism.platform.monitoring.StatsPoints.value;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.clickhouse.ClickHouseInserter;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseProperties;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class InstanceStatsCollectorTests extends IntegrationTestBase {

	@Autowired
	private QueryRunner queryRunner;
	@Autowired
	private PostgresStatsCollector postgresStats;
	@Autowired
	private MonitoringProperties properties;
	@Autowired
	private Client clickHouse;
	@Autowired
	private ClickHouseProperties clickHouseProperties;
	@Autowired
	private ClickHouseInserter inserter;

	private void insertEvents(int count) throws Exception {
		clickHouse.execute("INSERT INTO events (project_id, event_name, timestamp, retention_days, properties) "
			+ "SELECT toUUID('" + UUID.randomUUID() + "'), 'stats_test', now64(3), 30, "
			+ "CAST('{\"first\":1,\"second\":\"x\"}' AS JSON) FROM numbers(" + count + ")").get();
	}

	@Test
	void clickHouseFiguresCoverEventsStorageAndTheServer() throws Exception {
		clickHouse.execute("TRUNCATE TABLE events").get();
		insertEvents(3);

		List<ValidatedMetric> events = collect(new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties), Instant.now());

		assertThat(names(events)).contains("events_stored", "events_latest_age_seconds", "events_last_hour",
			"events_last_day", "events_avg_per_hour", "events_properties_per_event", "events_projects_week",
			"events_types_week", "storage_disk_bytes", "storage_uncompressed_bytes", "storage_compression_ratio",
			"storage_bytes_per_event", "storage_parts", "storage_disk_free_bytes", "storage_disk_total_bytes",
			"clickhouse_queries_running", "clickhouse_memory_tracked_bytes", "clickhouse_async_insert_queue",
			"clickhouse_merges_running", "clickhouse_uptime_seconds", "clickhouse_cpu_ratio");
		assertThat(value(events, "events_stored")).isGreaterThanOrEqualTo(3);
		assertThat(value(events, "events_last_hour")).isGreaterThanOrEqualTo(3);
		assertThat(value(events, "events_last_day")).isGreaterThanOrEqualTo(3);
		assertThat(value(events, "events_properties_per_event")).as("the sample is exactly the three seeded events")
			.isEqualTo(2.0);
		assertThat(value(events, "events_latest_age_seconds")).isLessThan(3600);
		assertThat(value(events, "clickhouse_cpu_ratio")).isBetween(0.0, 1.0);
		assertThat(names(events)).doesNotContain("clickhouse_query_cpu_ms", "clickhouse_ingest_cpu_ms");
		assertThat(value(events, "storage_disk_bytes")).isPositive();
		assertThat(value(events, "storage_disk_total_bytes")).isGreaterThan(value(events, "storage_disk_free_bytes") - 1);
	}

	@Test
	void theCostlyFiguresAreReadOnlyOnceEverySlowInterval() throws Exception {
		ClickHouseStatsCollector clickHouseStats = new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties);
		Instant start = Instant.now();
		insertEvents(2);
		double first = value(collect(clickHouseStats, start), "events_last_day");

		insertEvents(5);
		Duration slowInterval = properties.slowInterval();
		List<ValidatedMetric> before = collect(clickHouseStats, start.plus(slowInterval.dividedBy(2)));
		List<ValidatedMetric> after = collect(clickHouseStats, start.plus(slowInterval));

		assertThat(value(before, "events_last_day")).isEqualTo(first);
		assertThat(before).filteredOn((point) -> point.name().equals("events_last_day"))
			.allSatisfy((point) -> assertThat(point.end()).isEqualTo(start.plus(slowInterval.dividedBy(2))));
		assertThat(value(after, "events_last_day")).isEqualTo(first + 5);
	}

	@Test
	void theCpuTimeOfQueriesAndInsertsIsPublishedPerWindowFromTheSecondSample() throws Exception {
		ClickHouseStatsCollector clickHouseStats = new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties);
		Instant start = Instant.now().minusSeconds(2);
		collect(clickHouseStats, start);

		queryRunner.run("SELECT sum(cityHash64(number)) FROM numbers(2000000)", Map.of(), Map.of());
		String row = "{\"project_id\":\"" + UUID.randomUUID() + "\",\"event_name\":\"cpu_test\","
			+ "\"timestamp\":\"2026-01-01 00:00:00.000\",\"retention_days\":30,\"properties\":{}}\n";
		inserter.insert("events", row.getBytes(StandardCharsets.UTF_8), UUID.randomUUID().toString());
		clickHouse.execute("SYSTEM FLUSH LOGS").get();
		List<ValidatedMetric> events = collect(clickHouseStats, Instant.now().plusSeconds(2));

		assertThat(value(events, "clickhouse_query_cpu_ms")).isPositive();
		assertThat(value(events, "clickhouse_ingest_cpu_ms")).isPositive();
		assertThat(events).filteredOn((point) -> point.name().endsWith("_cpu_ms"))
			.extracting(ValidatedMetric::kind).containsOnly(MetricKind.COUNTER);
	}

	@Test
	void theCpuCursorOnlyMovesForwardWhenItsBatchIsStored() throws Exception {
		ClickHouseStatsCollector clickHouseStats = new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties);
		collect(clickHouseStats, Instant.now().minusSeconds(2));
		clickHouseStats.rollback();

		assertThat(names(collect(clickHouseStats, Instant.now().minusSeconds(2)))).as("the cursor is back to unset")
			.doesNotContain("clickhouse_query_cpu_ms");
		queryRunner.run("SELECT sum(cityHash64(number)) FROM numbers(2000000)", Map.of(), Map.of());
		clickHouse.execute("SYSTEM FLUSH LOGS").get();
		assertThat(names(collect(clickHouseStats, Instant.now().plusSeconds(2)))).as("a staged cursor is used at once")
			.contains("clickhouse_query_cpu_ms");
	}

	@Test
	void postgresFiguresCoverConnectionsSizeJobsAndMail() {
		List<ValidatedMetric> events = collect(postgresStats, Instant.now());

		assertThat(names(events)).contains("postgres_connections_active", "postgres_connections",
			"postgres_database_bytes", "scheduler_executions_due", "scheduler_executions_running",
			"scheduler_executions_failed", "scheduler_oldest_due_seconds", "mail_queued", "mail_retrying");
		assertThat(value(events, "postgres_connections")).isPositive();
		assertThat(value(events, "postgres_database_bytes")).isPositive();
	}
}
