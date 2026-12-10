package cc.fascinated.prism.analytics.clickhouse;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MetricRetentionApplierTests extends IntegrationTestBase {

	@Autowired
	private Client clickHouse;

	private String ddl(String table) {
		return clickHouse.queryAll("SELECT create_table_query FROM system.tables WHERE database = currentDatabase() "
			+ "AND name = '" + table + "'").get(0).getString("create_table_query");
	}

	@Test
	void rawAndRollupTablesGetTheirRetention() {
		assertThat(ddl("metric_samples")).contains("toIntervalDay(14)");
		assertThat(ddl("metric_buckets")).contains("toIntervalDay(14)");
		assertThat(ddl("metric_series")).contains("toIntervalDay(14)");
		assertThat(ddl("metric_samples_5m")).contains("toIntervalDay(90)");
		assertThat(ddl("metric_buckets_5m")).contains("toIntervalDay(90)");
		assertThat(ddl("metric_samples_1h")).contains("toIntervalDay(400)");
		assertThat(ddl("metric_buckets_1h")).contains("toIntervalDay(400)");
	}

	@Test
	void dailyRollupsKeepEverything() {
		assertThat(ddl("metric_samples_1d")).doesNotContain("TTL");
		assertThat(ddl("metric_buckets_1d")).doesNotContain("TTL");
	}
}
