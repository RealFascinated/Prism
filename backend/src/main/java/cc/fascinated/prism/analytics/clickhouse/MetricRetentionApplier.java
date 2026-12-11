package cc.fascinated.prism.analytics.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sets the TTL of the metric tables to the days in {@link MetricRetentionProperties}: the raw tables, and the 5 minute
 * and hourly rollups. The daily rollups have no TTL. {@code metric_series} is kept as long as the longest rollup that
 * expires, because a rollup row without its series has no labels to group or filter by. A migration cannot read a property, so the tables are created with
 * the default days and this step moves them to the configured value. A table that already has the TTL is left alone,
 * so a restart never rewrites parts.
 */
public class MetricRetentionApplier {

	private static final Logger LOGGER = LoggerFactory.getLogger(MetricRetentionApplier.class);

	private final Client client;
	private final MetricRetentionProperties properties;

	/**
	 * Creates the applier.
	 *
	 * @param client     the client to run statements on, with the Prism database as default
	 * @param properties the retention of each metric table group
	 */
	public MetricRetentionApplier(Client client, MetricRetentionProperties properties) {
		this.client = client;
		this.properties = properties;
	}

	/**
	 * Applies the retention to every metric table whose TTL differs.
	 *
	 * @throws IllegalStateException if ClickHouse refuses a change
	 */
	public void apply() {
		Map<String, Retention> retentionByTable = new LinkedHashMap<>();
		for (String table : List.of("metric_samples", "metric_buckets")) {
			retentionByTable.put(table, new Retention("timestamp", properties.rawRetentionDays()));
		}
		for (String table : List.of("metric_samples_5m", "metric_buckets_5m")) {
			retentionByTable.put(table, new Retention("start", properties.fiveMinuteRetentionDays()));
		}
		for (String table : List.of("metric_samples_1h", "metric_buckets_1h")) {
			retentionByTable.put(table, new Retention("start", properties.hourlyRetentionDays()));
		}
		retentionByTable.put("metric_series", new Retention("last_seen", properties.hourlyRetentionDays()));
		for (Map.Entry<String, Retention> entry : retentionByTable.entrySet()) {
			String expected = "TTL " + entry.getValue().column() + " + toIntervalDay(" + entry.getValue().days() + ")";
			List<GenericRecord> tables = client.queryAll("SELECT create_table_query FROM system.tables "
				+ "WHERE database = currentDatabase() AND name = {table:String}", Map.of("table", entry.getKey()));
			if (tables.isEmpty() || tables.get(0).getString("create_table_query").contains(expected)) {
				continue;
			}
			try {
				client.execute("ALTER TABLE {table:Identifier} MODIFY " + expected, Map.of("table", entry.getKey()))
					.join();
			} catch (Exception exception) {
				throw new IllegalStateException("ClickHouse refused the retention of " + entry.getKey() + ": "
					+ exception.getMessage(), exception);
			}
			LOGGER.info("Set the retention of {} to {} days", entry.getKey(), entry.getValue().days());
		}
	}

	private record Retention(String column, int days) {
	}
}
