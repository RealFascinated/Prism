package cc.fascinated.prism.analytics.clickhouse.sql;

import cc.fascinated.prism.analytics.query.config.QueryProperties;
import com.clickhouse.client.api.query.QuerySettings;
import com.clickhouse.data.ClickHouseFormat;
import java.time.Duration;

/**
 * Builds the guardrails every ClickHouse read runs under, so each read path gets the same limits and a limit cannot
 * apply to one path and not to another.
 */
public final class ClickHouseQuerySettings {

	/** {@code log_comment} on every read, so the instance metrics can sum the CPU the reads cost from the query log. */
	public static final String QUERY_LOG_COMMENT = "prism-query";

	/** {@code log_comment} on every ingest insert, for the same reason as {@link #QUERY_LOG_COMMENT}. */
	public static final String INGEST_LOG_COMMENT = "prism-ingest";

	/**
	 * Builds the settings that cap one read's time, memory and rows read. {@code wait_end_of_query} makes ClickHouse
	 * report a limit hit as an error status and not as a response cut off halfway, and the response comes back as
	 * {@code RowBinaryWithNamesAndTypes}, the binary format the readers decode without a text parse. ClickHouse does not
	 * look for comparisons that follow from others: the statements state every one that helps, and the search is a
	 * measurable part of planning a small read.
	 *
	 * @param maxExecutionTime ClickHouse {@code max_execution_time}, in whole seconds and at least one
	 * @param maxMemoryUsage   ClickHouse {@code max_memory_usage} in bytes
	 * @param maxRowsToRead    ClickHouse {@code max_rows_to_read}
	 * @return the settings to run one read with
	 */
	public static QuerySettings guardrails(Duration maxExecutionTime, long maxMemoryUsage, long maxRowsToRead) {
		return new QuerySettings()
			.setFormat(ClickHouseFormat.RowBinaryWithNamesAndTypes)
			.serverSetting("max_execution_time", Long.toString(Math.max(1, maxExecutionTime.toSeconds())))
			.serverSetting("max_memory_usage", Long.toString(maxMemoryUsage))
			.serverSetting("max_rows_to_read", Long.toString(maxRowsToRead))
			.serverSetting("wait_end_of_query", "1")
			.serverSetting("optimize_and_compare_chain", "0")
			.serverSetting("log_comment", QUERY_LOG_COMMENT);
	}

	/**
	 * Builds the guardrails from the configured query limits.
	 *
	 * @param properties the configured query limits
	 * @return the settings to run one read with
	 * @see #guardrails(Duration, long, long)
	 */
	public static QuerySettings guardrails(QueryProperties properties) {
		return guardrails(properties.maxExecutionTime(), properties.maxMemoryUsage(), properties.maxRowsToRead());
	}

	/**
	 * Returns settings that turn off statistics-based query planning for a fixed-shape read, where estimating
	 * selectivity costs more than the estimate saves.
	 *
	 * @return new settings with statistics-based planning disabled
	 */
	public static QuerySettings withoutStatistics() {
		return withoutStatistics(new QuerySettings());
	}

	/**
	 * Turns off statistics-based query planning on a fixed-shape read's settings.
	 *
	 * @param settings the read's settings
	 * @return the same settings with statistics-based planning disabled
	 */
	public static QuerySettings withoutStatistics(QuerySettings settings) {
		return settings.serverSetting("use_statistics", "0");
	}
}
