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
import cc.fascinated.prism.support.Await;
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
			"clickhouse_merges_running", "clickhouse_uptime_seconds");
		assertThat(value(events, "events_stored")).isGreaterThanOrEqualTo(3);
		assertThat(value(events, "events_last_hour")).isGreaterThanOrEqualTo(3);
		assertThat(value(events, "events_last_day")).isGreaterThanOrEqualTo(3);
		assertThat(value(events, "events_properties_per_event")).as("the sample is exactly the three seeded events")
			.isEqualTo(2.0);
		assertThat(value(events, "events_latest_age_seconds")).isLessThan(3600);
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
		List<ValidatedMetric> events = collect(clickHouseStats, Instant.now().plusSeconds(20));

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
		assertThat(names(collect(clickHouseStats, Instant.now().plusSeconds(20)))).as("a staged cursor is used at once")
			.contains("clickhouse_query_cpu_ms");
	}

	@Test
	void aStatementThatFinishedJustBeforeASampleIsCountedByTheNextOneWithoutFlushingTheQueryLog() throws Exception {
		ClickHouseStatsCollector clickHouseStats = new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties);
		Instant now = Instant.now();
		collect(clickHouseStats, now.minusSeconds(20));
		String marker = "lag_" + UUID.randomUUID().toString().replace("-", "");
		queryRunner.run("SELECT sum(cityHash64(number)) /* " + marker + " */ FROM numbers(5000000)", Map.of(), Map.of());

		List<ValidatedMetric> sameWindow = collect(clickHouseStats, now.plusSeconds(1));
		Await.untilAsserted(() -> assertThat(clickHouse.queryAll("SELECT count() FROM system.query_log WHERE "
			+ "type = 'QueryFinish' AND query LIKE '%" + marker + "%'").getFirst().getLong(1)).isPositive());
		List<ValidatedMetric> nextWindow = collect(clickHouseStats, now.plusSeconds(31));

		assertThat(sameWindow).as("the window stops 15 seconds before the sample").filteredOn(
			(point) -> point.name().equals("clickhouse_query_cpu_ms")).isEmpty();
		assertThat(value(nextWindow, "clickhouse_query_cpu_ms")).isPositive();
	}

	@Test
	void theMonitorsOwnStatementsAreNotCountedAsDashboardQueries() throws Exception {
		collect(new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties), Instant.now());
		clickHouse.execute("SYSTEM FLUSH LOGS").get();

		assertThat(ClickHouseStatsCollector.CPU_MS_EVENTS).doesNotContainKey(ClickHouseStatsCollector.MONITOR_LOG_COMMENT);
		assertThat(clickHouse.queryAll("SELECT count() FROM system.query_log WHERE log_comment = '"
			+ ClickHouseStatsCollector.MONITOR_LOG_COMMENT + "'").getFirst().getLong(1)).isPositive();
	}

	@Test
	void eventWindowsAreTrailingAndLatestAgeUsesTheReceivedTime() throws Exception {
		clickHouse.execute("TRUNCATE TABLE events").get();
		String insert = "INSERT INTO events (project_id, event_name, timestamp, received_at, retention_days, properties) "
			+ "SELECT toUUID('" + UUID.randomUUID() + "'), 'window_test', now64(3), now64(3) - INTERVAL %s, 30, "
			+ "CAST('{}' AS JSON) FROM numbers(%d)";
		clickHouse.execute(String.format(insert, "30 MINUTE", 2)).get();
		clickHouse.execute(String.format(insert, "90 MINUTE", 3)).get();
		clickHouse.execute(String.format(insert, "30 HOUR", 5)).get();

		List<ValidatedMetric> events = collect(new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties), Instant.now());

		assertThat(value(events, "events_last_hour")).isEqualTo(2.0);
		assertThat(value(events, "events_last_day")).isEqualTo(5.0);
		assertThat(value(events, "events_avg_per_hour")).isEqualTo(5.0 / 24);
		assertThat(value(events, "events_latest_age_seconds")).isBetween(1700.0, 2000.0);
	}

	@Test
	void eventTypesCountDistinctNamesAcrossProjects() throws Exception {
		clickHouse.execute("TRUNCATE TABLE events").get();
		clickHouse.execute("TRUNCATE TABLE events_hourly").get();
		for (int project = 0; project < 2; project++) {
			clickHouse.execute("INSERT INTO events (project_id, event_name, timestamp, retention_days, properties) "
				+ "SELECT toUUID('" + UUID.randomUUID() + "'), concat('shared_', toString(number % 2)), now64(3), 30, "
				+ "CAST('{}' AS JSON) FROM numbers(4)").get();
		}

		List<ValidatedMetric> events = collect(new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties), Instant.now());

		assertThat(value(events, "events_projects_week")).isEqualTo(2.0);
		assertThat(value(events, "events_types_week")).isEqualTo(2.0);
	}

	@Test
	void propertiesPerEventCountTopLevelKeysOfEveryProjectNotNestedPaths() throws Exception {
		clickHouse.execute("TRUNCATE TABLE events").get();
		clickHouse.execute("INSERT INTO events (project_id, event_name, timestamp, retention_days, properties) "
			+ "SELECT toUUID('" + UUID.randomUUID() + "'), 'nested_test', now64(3) + number, 30, "
			+ "CAST('{\"plan\":\"pro\",\"user\":{\"id\":1,\"role\":\"admin\"}}' AS JSON) FROM numbers(4)").get();
		clickHouse.execute("INSERT INTO events (project_id, event_name, timestamp, retention_days, properties) "
			+ "SELECT toUUID('" + UUID.randomUUID() + "'), 'flat_test', now64(3) + number, 30, "
			+ "CAST('{\"a\":1,\"b\":2,\"c\":3,\"d\":4}' AS JSON) FROM numbers(4)").get();

		List<ValidatedMetric> events = collect(new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties), Instant.now());

		assertThat(value(events, "events_properties_per_event")).isEqualTo(3.0);
	}

	@Test
	void theRunningQueryFiguresLeaveOutTheMonitorsOwnStatement() throws Exception {
		Thread sleeper = new Thread(() -> queryRunner.run("SELECT sleep(3)", Map.of(), Map.of()));
		sleeper.start();
		Await.untilAsserted(() -> assertThat(clickHouse.queryAll("SELECT count() FROM system.processes WHERE query "
			+ "LIKE 'SELECT sleep(3)%'").getFirst().getLong(1)).isPositive());

		List<ValidatedMetric> events = collect(new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties), Instant.now());
		sleeper.join();

		assertThat(value(events, "clickhouse_queries_running")).isGreaterThanOrEqualTo(1.0);
		assertThat(clickHouse.queryAll("SELECT value FROM system.metrics WHERE metric = 'Query'").getFirst()
			.getLong(1)).as("a bare read counts itself").isGreaterThanOrEqualTo(1);
	}

	@Test
	void postgresActiveConnectionsLeaveOutTheMonitorsOwnConnection() throws Exception {
		Thread sleeper = new Thread(() -> jdbcTemplate.execute("SELECT pg_sleep(3)"));
		sleeper.start();
		Await.untilAsserted(() -> assertThat(jdbcTemplate.queryForObject(
			"SELECT count(*) FROM pg_stat_activity WHERE query LIKE 'SELECT pg_sleep(3)%' AND state = 'active'",
			Long.class)).isPositive());

		long activeBefore = activeOtherSessions();
		double active = value(collect(postgresStats, Instant.now()), "postgres_connections_active");
		long activeAfter = activeOtherSessions();
		sleeper.join();

		// Other sessions (scheduler polls, pooled idle work) can start or stop between the snapshots, so the figure
		// must lie between them; a monitor that counted its own connection would sit one above both.
		assertThat(active).isBetween((double) Math.min(activeBefore, activeAfter),
			(double) Math.max(activeBefore, activeAfter));
		assertThat(active).isGreaterThanOrEqualTo(1.0);
	}

	/**
	 * Counts the active sessions of the database other than the one running this query, the same population the
	 * connections figure is taken from.
	 *
	 * @return how many other sessions are executing a statement right now
	 */
	private long activeOtherSessions() {
		return jdbcTemplate.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE datname = current_database() "
			+ "AND state = 'active' AND pid <> pg_backend_pid()", Long.class);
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
