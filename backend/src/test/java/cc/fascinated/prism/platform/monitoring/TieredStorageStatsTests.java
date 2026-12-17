package cc.fascinated.prism.platform.monitoring;

import static cc.fascinated.prism.platform.monitoring.StatsPoints.collect;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseMetrics;
import cc.fascinated.prism.analytics.clickhouse.migration.ClickHouseStoragePolicyApplier;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import cc.fascinated.prism.support.ClickHouseTestDatabase;
import cc.fascinated.prism.support.SharedClickHouse;
import cc.fascinated.prism.support.TestProperties;
import com.clickhouse.client.api.Client;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class TieredStorageStatsTests {

	private static ClickHouseTestDatabase database;
	static final Set<String> TIERED_EVENTS = Set.of("clickhouse_disk_free_bytes", "clickhouse_disk_total_bytes",
		"clickhouse_disk_free_ratio", "clickhouse_tier_data_bytes", "clickhouse_tier_parts", "clickhouse_moves_running",
		"clickhouse_cache_bytes", "clickhouse_cache_elements", "clickhouse_move_pool_tasks");
	static final Set<String> COUNTER_EVENTS = Set.of("clickhouse_cache_read_bytes",
		"clickhouse_source_read_bytes", "clickhouse_s3_read_requests", "clickhouse_s3_write_requests",
		"clickhouse_s3_read_errors", "clickhouse_s3_write_errors");
	private static Client client;
	private static QueryRunner queryRunner;
	private static MonitoringProperties monitoringProperties;

	@BeforeAll
	static void startContainer() {
		database = ClickHouseTestDatabase.migrated(SharedClickHouse.tiered());
		client = database.client();
		new ClickHouseStoragePolicyApplier(client, "prism_tiered").apply();
		client.execute("INSERT INTO events (project_id, event_name, timestamp, retention_days, properties) "
			+ "SELECT toUUID('" + UUID.randomUUID() + "'), 'tier_test', now64(3), 30, CAST('{}' AS JSON) "
			+ "FROM numbers(10)").join();
		QueryProperties queryProperties = TestProperties.query();
		monitoringProperties = TestProperties.monitoring();
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		queryRunner = new QueryRunner(queryProperties, client, new ClickHouseMetrics(registry),
			new SlowQueryRecorder(queryProperties, monitoringProperties, Clock.systemUTC(), registry));
	}

	@AfterAll
	static void stopContainer() {
		database.close();
	}

	private static ClickHouseProperties properties(String storagePolicy) {
		return TestProperties.clickHouse(SharedClickHouse.tiered().getHttpUrl(), SharedClickHouse.tiered().getUsername(),
			SharedClickHouse.tiered().getPassword(), database.name(), storagePolicy);
	}

	private static Set<String> names(List<ValidatedMetric> points) {
		return points.stream().map(ValidatedMetric::name).collect(Collectors.toSet());
	}

	@Test
	void tieredFiguresAreCollectedPerDiskWhenAPolicyIsSet() {
		ClickHouseStatsCollector collector = new ClickHouseStatsCollector(queryRunner, monitoringProperties,
			properties("prism_tiered"));

		List<ValidatedMetric> first = collect(collector, Instant.now());
		List<ValidatedMetric> second = collect(collector, Instant.now());

		assertThat(names(first)).containsAll(TIERED_EVENTS);
		assertThat(first).filteredOn((point) -> point.name().equals("clickhouse_disk_free_bytes"))
			.extracting((point) -> point.labels().get("disk")).contains("default", "cold");
		assertThat(first).filteredOn((point) -> point.name().equals("clickhouse_tier_data_bytes"))
			.extracting((point) -> point.labels().get("disk")).contains("default");
		assertThat(names(first)).doesNotContain("clickhouse_s3_read_requests", "clickhouse_cache_read_bytes");
		assertThat(second).filteredOn((point) -> COUNTER_EVENTS.contains(point.name()))
			.allSatisfy((point) -> assertThat(point.kind()).isEqualTo(MetricKind.COUNTER));
	}

	@Test
	void noTieredFigureIsCollectedWithoutAPolicy() {
		ClickHouseStatsCollector collector = new ClickHouseStatsCollector(queryRunner, monitoringProperties,
			properties(""));

		collect(collector, Instant.now());
		List<ValidatedMetric> points = collect(collector, Instant.now());

		assertThat(names(points)).doesNotContainAnyElementsOf(TIERED_EVENTS)
			.doesNotContain("clickhouse_s3_read_requests", "clickhouse_cache_read_bytes")
			.contains("storage_disk_free_bytes");
	}
}
