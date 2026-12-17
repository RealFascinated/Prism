package cc.fascinated.prism.analytics.clickhouse.write;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseMetrics;
import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.insert.InsertSettings;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Replaces the application's inserter with one that waits for every insert to be flushed, so tests can read back rows
 * as soon as the endpoint has answered instead of waiting out the production async-insert timeout.
 */
@TestConfiguration
public class SynchronousClickHouseInserterConfiguration {

	@Bean
	@Primary
	ClickHouseInserter synchronousClickHouseInserter(Client client, ClickHouseMetrics metrics,
		ClickHouseProperties properties) {
		return new ClickHouseInserter(client, metrics, properties) {
			@Override
			InsertSettings settings(String deduplicationToken) {
				return durableSettings(deduplicationToken);
			}
		};
	}
}
