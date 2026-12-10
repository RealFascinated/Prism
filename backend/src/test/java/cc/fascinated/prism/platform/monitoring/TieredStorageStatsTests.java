package cc.fascinated.prism.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.clickhouse.ClickHouseMigrator;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseProperties;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseMetrics;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseStoragePolicyApplier;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import cc.fascinated.prism.support.TestImages;
import com.clickhouse.client.api.Client;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.clickhouse.ClickHouseContainer;
import org.testcontainers.utility.MountableFile;

class TieredStorageStatsTests {

	private static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer(TestImages.CLICKHOUSE)
		.withCopyFileToContainer(MountableFile.forClasspathResource("clickhouse/tiered-storage.xml"),
			"/etc/clickhouse-server/config.d/tiered-storage.xml");
	private static final Set<String> TIERED_EVENTS = Set.of("clickhouse_disk_free_bytes", "clickhouse_disk_total_bytes",
		"clickhouse_disk_free_ratio", "clickhouse_tier_data_bytes", "clickhouse_tier_parts", "clickhouse_moves_running",
		"clickhouse_cache_bytes", "clickhouse_cache_elements", "clickhouse_move_pool_tasks");
	private static Client client;
	private static QueryRunner queryRunner;
	private static MonitoringProperties monitoringProperties;

	@BeforeAll
	static void startContainer() {
		CLICKHOUSE.start();
		client = new Client.Builder()
			.addEndpoint(CLICKHOUSE.getHttpUrl())
			.setUsername(CLICKHOUSE.getUsername())
			.setPassword(CLICKHOUSE.getPassword())
			.setDefaultDatabase(CLICKHOUSE.getDatabaseName())
			.build();
		new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN).migrate();
		new ClickHouseStoragePolicyApplier(client, "prism_tiered").apply();
		client.execute("INSERT INTO events (project_id, event_name, timestamp, retention_days, properties) "
			+ "SELECT toUUID('" + UUID.randomUUID() + "'), 'tier_test', now64(3), 30, CAST('{}' AS JSON) "
			+ "FROM numbers(10)").join();
		QueryProperties queryProperties = new QueryProperties(Duration.ofDays(400), 2000, 720, 50, 3, 10, 100,
			1000000L, Duration.ofSeconds(10), 2147483648L, 1000000000L, Duration.ofDays(7), 50, 100, 128,
			Duration.ofMillis(500), 20);
		monitoringProperties = new MonitoringProperties(Duration.ofSeconds(30), Duration.ofMinutes(5),
			new MonitoringProperties.Internal(true, 30));
		SimpleMeterRegistry registry = new SimpleMeterRegistry();
		queryRunner = new QueryRunner(queryProperties, client, new ClickHouseMetrics(registry),
			new SlowQueryRecorder(queryProperties, monitoringProperties, Clock.systemUTC(), registry));
	}

	@AfterAll
	static void stopContainer() {
		client.close();
		CLICKHOUSE.stop();
	}

	private static ClickHouseProperties properties(String storagePolicy) {
		return new ClickHouseProperties(CLICKHOUSE.getHttpUrl(), CLICKHOUSE.getUsername(), CLICKHOUSE.getPassword(),
			CLICKHOUSE.getDatabaseName(), 256, 16, Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofSeconds(1),
			Duration.ofSeconds(1), storagePolicy);
	}

	private static Set<String> names(List<ValidatedEvent> events) {
		return events.stream().map(ValidatedEvent::eventName).collect(Collectors.toSet());
	}

	@Test
	void tieredFiguresAreCollectedPerDiskWhenAPolicyIsSet() {
		ClickHouseStatsCollector collector = new ClickHouseStatsCollector(queryRunner, monitoringProperties,
			properties("prism_tiered"));

		List<ValidatedEvent> first = collector.collect(Instant.now());
		List<ValidatedEvent> second = collector.collect(Instant.now());

		assertThat(names(first)).containsAll(TIERED_EVENTS);
		assertThat(first).filteredOn((event) -> event.eventName().equals("clickhouse_disk_free_bytes"))
			.extracting((event) -> event.properties().get("disk")).contains("default", "cold");
		assertThat(first).filteredOn((event) -> event.eventName().equals("clickhouse_tier_data_bytes"))
			.extracting((event) -> event.properties().get("disk")).contains("default");
		assertThat(names(first)).doesNotContain("clickhouse_s3_read_requests", "clickhouse_cache_read_bytes");
		assertThat(names(second)).contains("clickhouse_s3_read_requests", "clickhouse_s3_write_requests",
			"clickhouse_s3_read_errors", "clickhouse_s3_write_errors", "clickhouse_cache_read_bytes",
			"clickhouse_source_read_bytes");
	}

	@Test
	void noTieredFigureIsCollectedWithoutAPolicy() {
		ClickHouseStatsCollector collector = new ClickHouseStatsCollector(queryRunner, monitoringProperties,
			properties(""));

		collector.collect(Instant.now());
		List<ValidatedEvent> events = collector.collect(Instant.now());

		assertThat(names(events)).doesNotContainAnyElementsOf(TIERED_EVENTS)
			.doesNotContain("clickhouse_s3_read_requests", "clickhouse_cache_read_bytes")
			.contains("storage_disk_free_bytes");
	}
}
