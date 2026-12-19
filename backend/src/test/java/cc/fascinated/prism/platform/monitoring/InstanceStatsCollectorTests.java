package cc.fascinated.prism.platform.monitoring;

import static cc.fascinated.prism.platform.monitoring.StatsPoints.collect;
import static cc.fascinated.prism.platform.monitoring.StatsPoints.names;
import static cc.fascinated.prism.platform.monitoring.StatsPoints.value;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.analytics.ingest.clickhouse.EventWriter;
import cc.fascinated.prism.analytics.ingest.commit.BatchKey;
import cc.fascinated.prism.analytics.ingest.commit.CommitTable;
import cc.fascinated.prism.analytics.ingest.commit.IngestBatch;
import cc.fascinated.prism.analytics.ingest.commit.IngestCommitter;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import cc.fascinated.prism.support.Await;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class InstanceStatsCollectorTests extends IntegrationTestBase {

	@Autowired
	private QueryRunner queryRunner;
	@Autowired
	private MonitoringProperties properties;
	@Autowired
	private Client clickHouse;
	@Autowired
	private ClickHouseProperties clickHouseProperties;
	@Autowired
	private IngestCommitter committer;

	private void insertEvents(int count) throws Exception {
		clickHouse.execute("INSERT INTO events (project_id, event_name, timestamp, retention_days, properties) "
			+ "SELECT toUUID('" + UUID.randomUUID() + "'), 'stats_test', now64(3), 30, "
			+ "CAST('{\"first\":1,\"second\":\"x\"}' AS JSON) FROM numbers(" + count + ")").get();
	}

	private void clearEvents() throws Exception {
		clickHouse.execute("TRUNCATE TABLE events").get();
		clickHouse.execute("TRUNCATE TABLE events_received_minute").get();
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
		UUID projectId = UUID.randomUUID();
		committer.commit(IngestBatch.of(BatchKey.of(projectId, UUID.randomUUID())).with(CommitTable.EVENTS,
			EventWriter.encode(projectId, 30, Instant.now(), List.of(new ValidatedEvent("cpu_test",
				Instant.parse("2026-01-01T00:00:00Z"), null, "generic", "", new LinkedHashMap<>())))));
		clickHouse.execute("SYSTEM FLUSH LOGS").get();
		List<ValidatedMetric> events = collect(clickHouseStats, Instant.now().plusSeconds(20));

		assertThat(value(events, "clickhouse_query_cpu_percent")).isPositive();
		assertThat(value(events, "clickhouse_ingest_cpu_percent")).isPositive();
	}

	@Test
	void theCpuCursorOnlyMovesForwardWhenItsBatchIsStored() throws Exception {
		ClickHouseStatsCollector clickHouseStats = new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties);
		collect(clickHouseStats, Instant.now().minusSeconds(2));
		clickHouseStats.rollback();

		assertThat(names(collect(clickHouseStats, Instant.now().minusSeconds(2)))).as("the cursor is back to unset")
			.doesNotContain("clickhouse_query_cpu_percent");
		queryRunner.run("SELECT sum(cityHash64(number)) FROM numbers(2000000)", Map.of(), Map.of());
		clickHouse.execute("SYSTEM FLUSH LOGS").get();
		assertThat(names(collect(clickHouseStats, Instant.now().plusSeconds(20)))).as("a staged cursor is used at once")
			.contains("clickhouse_query_cpu_percent");
	}

	@Test
	void eventWindowsAreTrailingAndLatestAgeUsesTheReceivedTime() throws Exception {
		clearEvents();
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
	void emptyAndOldEventsPublishZerosWithoutALatestAge() throws Exception {
		clearEvents();
		clickHouse.execute("INSERT INTO events (project_id, event_name, timestamp, received_at, retention_days, properties) "
			+ "SELECT toUUID('" + UUID.randomUUID() + "'), 'old_event', now64(3) - INTERVAL 10 DAY, "
			+ "now64(3) - INTERVAL 10 DAY, 30, CAST('{}' AS JSON)").get();
		List<ValidatedMetric> points = collect(new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties),
			Instant.now());

		assertThat(value(points, "events_last_hour")).isZero();
		assertThat(value(points, "events_last_day")).isZero();
		assertThat(names(points)).doesNotContain("events_latest_age_seconds");
	}

	@Test
	void livenessCountsRecentEventsAcrossProjectsAndIgnoresEmptyAndOldProjects() throws Exception {
		clearEvents();
		UUID recent = UUID.randomUUID();
		UUID old = UUID.randomUUID();
		clickHouse.execute("INSERT INTO events (project_id, event_name, timestamp, received_at, retention_days, properties) VALUES "
			+ "('" + recent + "', 'recent_now', now64(3), now64(3), 30, CAST('{}' AS JSON)), "
			+ "('" + recent + "', 'recent_now_2', now64(3), now64(3), 30, CAST('{}' AS JSON)), "
			+ "('" + recent + "', 'recent_30m', now64(3), now64(3) - INTERVAL 30 MINUTE, 30, CAST('{}' AS JSON)), "
			+ "('" + recent + "', 'recent_90m', now64(3), now64(3) - INTERVAL 90 MINUTE, 30, CAST('{}' AS JSON)), "
			+ "('" + old + "', 'old_10d', now64(3) - INTERVAL 10 DAY, now64(3) - INTERVAL 10 DAY, 30, CAST('{}' AS JSON))").get();
		List<ValidatedMetric> points = collect(new ClickHouseStatsCollector(queryRunner, properties, clickHouseProperties),
			Instant.now());

		assertThat(value(points, "events_last_hour")).isEqualTo(3.0);
		assertThat(value(points, "events_last_day")).isEqualTo(4.0);
		assertThat(value(points, "events_latest_age_seconds")).isBetween(0.0, 60.0);
	}

	@Test
	void eventTypesCountDistinctNamesAcrossProjects() throws Exception {
		clearEvents();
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
		clearEvents();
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
}
