package cc.fascinated.prism.analytics.clickhouse;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MetricRollupChainTests extends IntegrationTestBase {

	@Autowired
	private Client clickHouse;

	private static final LocalDate FIRST_DAY = LocalDate.now(ZoneOffset.UTC).minusDays(2);

	private static String at(int dayOffset, String time) {
		return FIRST_DAY.plusDays(dayOffset) + " " + time;
	}

	private void execute(String sql) throws Exception {
		clickHouse.execute(sql).get(30, TimeUnit.SECONDS).close();
	}

	private GenericRecord one(String sql) {
		return clickHouse.queryAll(sql).get(0);
	}

	@Test
	void hourlyAndDailySamplesMatchRawTotals() throws Exception {
		String project = UUID.randomUUID().toString();
		// Three 5 minute windows in hour 10:00, one in hour 11:00 and one on the next day, each in its own insert.
		String[][] rows = {
			{at(0, "10:01:00"), "1.5", "2", "1", "0.5", "1.0"},
			{at(0, "10:07:00"), "4.0", "3", "0", "1.0", "2.0"},
			{at(0, "10:58:00"), "2.5", "1", "0", "2.5", "2.5"},
			{at(0, "11:03:00"), "10.0", "4", "2", "0.0", "5.0"},
			{at(1, "00:30:00"), "7.0", "5", "0", "1.0", "3.0"}};
		for (String[] row : rows) {
			execute("INSERT INTO metric_samples (project_id, metric, fingerprint, timestamp, duration_ms, value, count, zero_count, min, max) "
				+ "VALUES ('" + project + "', 'm', 1, '" + row[0] + "', 60000, " + row[1] + ", " + row[2] + ", " + row[3] + ", " + row[4] + ", " + row[5] + ")");
		}
		GenericRecord raw = one("SELECT sum(value) AS value_sum, sum(count) AS observation_count, sum(zero_count) AS zero_observations, "
			+ "sum(duration_ms) / 1000 AS window_seconds, min(min) AS value_min, max(max) AS value_max "
			+ "FROM metric_samples WHERE project_id = '" + project + "'");
		for (String table : new String[] {"metric_samples_5m", "metric_samples_1h", "metric_samples_1d"}) {
			GenericRecord rollup = one("SELECT sum(value_sum) AS value_sum, sum(observation_count) AS observation_count, "
				+ "sum(zero_observations) AS zero_observations, sum(window_seconds) AS window_seconds, min(value_min) AS value_min, "
				+ "max(value_max) AS value_max FROM " + table + " WHERE project_id = '" + project + "'");
			for (String column : new String[] {"value_sum", "window_seconds", "value_min", "value_max"}) {
				assertThat(rollup.getDouble(column)).as(table + "." + column).isEqualTo(raw.getDouble(column));
			}
			for (String column : new String[] {"observation_count", "zero_observations"}) {
				assertThat(rollup.getLong(column)).as(table + "." + column).isEqualTo(raw.getLong(column));
			}
		}
		assertThat(one("SELECT count() AS total FROM (SELECT start FROM metric_samples_1h WHERE project_id = '" + project
			+ "' GROUP BY start)").getLong("total")).isEqualTo(3);
		assertThat(one("SELECT count() AS total FROM (SELECT start FROM metric_samples_1d WHERE project_id = '" + project
			+ "' GROUP BY start)").getLong("total")).isEqualTo(2);
		// The last reading per day is the one with the latest timestamp.
		assertThat(one("SELECT argMaxMerge(value_last) AS last FROM metric_samples_1d WHERE project_id = '" + project
			+ "' AND start = '" + at(0, "00:00:00") + "'").getDouble("last")).isEqualTo(10.0);
		assertThat(one("SELECT argMaxMerge(value_last) AS last FROM metric_samples_1h WHERE project_id = '" + project
			+ "' AND start = '" + at(0, "10:00:00") + "'").getDouble("last")).isEqualTo(2.5);
	}

	@Test
	void hourlyAndDailyBucketsMatchRawTotals() throws Exception {
		String project = UUID.randomUUID().toString();
		String[][] rows = {
			{at(0, "10:01:00"), "0", "3"},
			{at(0, "10:07:00"), "0", "4"},
			{at(0, "10:07:00"), "1", "5"},
			{at(0, "11:03:00"), "1", "6"},
			{at(1, "00:30:00"), "0", "7"}};
		for (String[] row : rows) {
			execute("INSERT INTO metric_buckets (project_id, metric, fingerprint, timestamp, idx, count) VALUES ('"
				+ project + "', 'm', 1, '" + row[0] + "', " + row[1] + ", " + row[2] + ")");
		}
		for (String table : new String[] {"metric_buckets_5m", "metric_buckets_1h", "metric_buckets_1d"}) {
			for (int idx = 0; idx <= 1; idx++) {
				long raw = one("SELECT sum(count) AS total FROM metric_buckets WHERE project_id = '" + project + "' AND idx = " + idx)
					.getLong("total");
				long rollup = one("SELECT sum(observations) AS total FROM " + table + " WHERE project_id = '" + project + "' AND idx = " + idx)
					.getLong("total");
				assertThat(rollup).as(table + " idx " + idx).isEqualTo(raw);
			}
		}
		assertThat(one("SELECT sum(observations) AS total FROM metric_buckets_1d WHERE project_id = '" + project
			+ "' AND start = '" + at(0, "00:00:00") + "'").getLong("total")).isEqualTo(18);
	}

	@Test
	void rawInsertsFeedOnlyTheFiveMinuteViewDirectly() {
		for (String view : new String[] {"metric_samples_1h_mv", "metric_samples_1d_mv", "metric_buckets_1h_mv", "metric_buckets_1d_mv"}) {
			assertThat(one("SELECT create_table_query AS ddl FROM system.tables WHERE database = currentDatabase() AND name = '" + view + "'")
				.getString("ddl")).as(view).doesNotContain("FROM " + "metric_samples ").doesNotContain("metric_buckets\n");
		}
		assertThat(one("SELECT count() AS total FROM system.tables WHERE database = currentDatabase() AND engine = 'MaterializedView' "
			+ "AND name LIKE 'metric_%'").getLong("total")).isEqualTo(6);
	}
}
