package cc.fascinated.prism.analytics.clickhouse;

import static org.assertj.core.api.Assertions.assertThat;

import com.clickhouse.client.api.insert.InsertSettings;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ClickHouseInserterTests {

	@Test
	void insertsCoalesceAcrossRequestsWithExplicitBatchingSettings() {
		ClickHouseProperties properties = new ClickHouseProperties("u", "u", "p", "d", 256, 16, Duration.ofSeconds(5),
			Duration.ofSeconds(30), Duration.ofSeconds(1), Duration.ofMillis(1500), "");
		ClickHouseInserter inserter = new ClickHouseInserter(null, new ClickHouseMetrics(new SimpleMeterRegistry()),
			properties);

		Map<String, Object> sent = inserter.settings("token-1").getAllSettings();

		assertThat(sent).containsEntry("clickhouse_setting_async_insert", "1")
			.containsEntry("clickhouse_setting_wait_for_async_insert", "1")
			.containsEntry("clickhouse_setting_async_insert_use_adaptive_busy_timeout", "0")
			.containsEntry("clickhouse_setting_async_insert_busy_timeout_ms", "1500")
			.containsEntry("clickhouse_setting_async_insert_max_data_size", "10485760")
			.containsEntry("clickhouse_setting_async_insert_deduplicate", "1")
			.containsEntry("clickhouse_setting_insert_deduplication_token", "token-1");
	}
}
