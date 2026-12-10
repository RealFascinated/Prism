package cc.fascinated.prism.analytics.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sets the TTL of the raw metric tables to {@code prism.metrics.raw-retention-days}. A migration cannot read a property,
 * so the tables are created with 14 days and this step moves them to the configured value. A table that already has
 * the TTL is left alone, so a restart never rewrites parts.
 */
public class MetricRetentionApplier {

	private static final Logger LOGGER = LoggerFactory.getLogger(MetricRetentionApplier.class);

	/** Table name to the column its TTL counts from. */
	private static final Map<String, String> TTL_COLUMN_BY_TABLE =
		Map.of("metric_samples", "timestamp", "metric_buckets", "timestamp", "metric_series", "last_seen");

	private final Client client;
	private final int retentionDays;

	/**
	 * Creates the applier.
	 *
	 * @param client        the client to run statements on, with the Prism database as default
	 * @param retentionDays days to keep raw metric data, at least 1
	 */
	public MetricRetentionApplier(Client client, int retentionDays) {
		this.client = client;
		this.retentionDays = retentionDays;
	}

	/**
	 * Applies the retention to every raw metric table whose TTL differs.
	 *
	 * @throws IllegalStateException if ClickHouse refuses a change
	 */
	public void apply() {
		String expected = "toIntervalDay(" + retentionDays + ")";
		for (Map.Entry<String, String> entry : TTL_COLUMN_BY_TABLE.entrySet()) {
			List<GenericRecord> tables = client.queryAll("SELECT create_table_query FROM system.tables "
				+ "WHERE database = currentDatabase() AND name = {table:String}", Map.of("table", entry.getKey()));
			if (tables.isEmpty() || tables.get(0).getString("create_table_query").contains(
				"TTL " + entry.getValue() + " + " + expected)) {
				continue;
			}
			try {
				client.execute("ALTER TABLE {table:Identifier} MODIFY TTL " + entry.getValue() + " + " + expected,
					Map.of("table", entry.getKey())).join();
			} catch (Exception exception) {
				throw new IllegalStateException("ClickHouse refused the retention of " + entry.getKey() + ": "
					+ exception.getMessage(), exception);
			}
			LOGGER.info("Set the retention of {} to {} days", entry.getKey(), retentionDays);
		}
	}
}
