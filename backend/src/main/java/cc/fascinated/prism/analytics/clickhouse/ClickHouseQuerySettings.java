package cc.fascinated.prism.analytics.clickhouse;

import com.clickhouse.client.api.query.QuerySettings;
import java.time.Duration;

/**
 * Builds the guardrails every ClickHouse read runs under, so each read path gets the same limits and a limit cannot
 * apply to one path and not to another.
 */
public final class ClickHouseQuerySettings {

	/**
	 * Builds the settings that cap one read's time, memory and rows read. {@code wait_end_of_query} makes ClickHouse
	 * report a limit hit as an error status and not as a response cut off halfway.
	 *
	 * @param maxExecutionTime ClickHouse {@code max_execution_time}, in whole seconds and at least one
	 * @param maxMemoryUsage   ClickHouse {@code max_memory_usage} in bytes
	 * @param maxRowsToRead    ClickHouse {@code max_rows_to_read}
	 * @return the settings to run one read with
	 */
	public static QuerySettings guardrails(Duration maxExecutionTime, long maxMemoryUsage, long maxRowsToRead) {
		return new QuerySettings()
			.serverSetting("max_execution_time", Long.toString(Math.max(1, maxExecutionTime.toSeconds())))
			.serverSetting("max_memory_usage", Long.toString(maxMemoryUsage))
			.serverSetting("max_rows_to_read", Long.toString(maxRowsToRead))
			.serverSetting("wait_end_of_query", "1");
	}
}
