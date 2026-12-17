package cc.fascinated.prism.analytics.clickhouse.write;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseMetrics;
import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import com.clickhouse.client.api.insert.InsertSettings;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class ClickHouseInserterTests {

	@Test
	void insertsCoalesceAcrossRequestsWithExplicitBatchingSettings() {
		ClickHouseProperties properties = new ClickHouseProperties("u", "u", "p", "d", 256, 16, Duration.ofSeconds(5),
			Duration.ofSeconds(30), Duration.ofSeconds(1), Duration.ofMillis(1500), "");
		ClickHouseInserter inserter = new ClickHouseInserter(null, new ClickHouseMetrics(new SimpleMeterRegistry()),
			properties);

		Map<String, Object> sent = inserter.settings("token-1").getAllSettings();

		assertThat(sent).containsEntry("clickhouse_setting_log_comment", "prism-ingest")
			.containsEntry("clickhouse_setting_async_insert", "1")
			.containsEntry("clickhouse_setting_wait_for_async_insert", "0")
			.containsEntry("clickhouse_setting_async_insert_use_adaptive_busy_timeout", "0")
			.containsEntry("clickhouse_setting_async_insert_busy_timeout_ms", "1500")
			.containsEntry("clickhouse_setting_async_insert_max_data_size", "10485760")
			.containsEntry("clickhouse_setting_async_insert_max_query_number", "10000")
			.containsEntry("clickhouse_setting_async_insert_deduplicate", "1")
			.containsEntry("clickhouse_setting_insert_deduplication_token", "token-1");
	}

	@Test
	void durableInsertsWaitForTheFlushWithAShortBusyTimeout() {
		ClickHouseInserter inserter = new ClickHouseInserter(null, new ClickHouseMetrics(new SimpleMeterRegistry()),
			ClickHousePropertiesBinding.defaults());

		Map<String, Object> sent = inserter.durableSettings("token-2").getAllSettings();

		assertThat(sent).containsEntry("clickhouse_setting_log_comment", "prism-ingest")
			.containsEntry("clickhouse_setting_async_insert", "1")
			.containsEntry("clickhouse_setting_wait_for_async_insert", "1")
			.containsEntry("clickhouse_setting_async_insert_use_adaptive_busy_timeout", "0")
			.containsEntry("clickhouse_setting_async_insert_busy_timeout_ms", "25")
			.containsEntry("clickhouse_setting_async_insert_deduplicate", "1")
			.containsEntry("clickhouse_setting_insert_deduplication_token", "token-2");
	}

	@Test
	void defaultsAcknowledgeBeforeTheSixtySecondFlush() {
		ClickHouseProperties defaults = ClickHousePropertiesBinding.defaults();

		assertThat(defaults.asyncInsertBusyTimeout()).isEqualTo(Duration.ofSeconds(60));
		assertThat(defaults.socketTimeout()).isEqualTo(Duration.ofSeconds(30));
		assertThat(defaults.ingestMaxConnections()).isEqualTo(256);
	}

	private static final class ClickHousePropertiesBinding {

		static ClickHouseProperties defaults() {
			return new Binder(new MapConfigurationPropertySource(Map.of("prism.clickhouse.url", "http://localhost:8123")))
				.bind("prism.clickhouse", ClickHouseProperties.class).get();
		}
	}
}
