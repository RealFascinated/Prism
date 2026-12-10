package cc.fascinated.prism.analytics.query.service;

import cc.fascinated.prism.analytics.clickhouse.ClickHouseFailures;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseMetrics;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.platform.monitoring.SlowQueryRecorder;
import cc.fascinated.prism.analytics.clickhouse.ClickHouseConfiguration;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import com.clickhouse.client.api.Client;
import org.springframework.beans.factory.annotation.Qualifier;
import com.clickhouse.client.api.query.GenericRecord;
import com.clickhouse.client.api.query.QuerySettings;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Runs read statements on ClickHouse under the per-query guardrails, so every read endpoint gets the same limits. A
 * statement slower than {@code prism.query.slow-threshold} is handed to the {@link SlowQueryRecorder}, which keeps
 * only its SQL template and never the parameter values.
 */
@Component
public class QueryRunner {

	private static final Logger LOGGER = LoggerFactory.getLogger(QueryRunner.class);

	private final QueryProperties properties;
	private final Client client;
	private final ClickHouseMetrics metrics;
	private final SlowQueryRecorder slowQueryRecorder;

	public QueryRunner(QueryProperties properties,
		@Qualifier(ClickHouseConfiguration.QUERY_CLIENT) Client client, ClickHouseMetrics metrics,
		SlowQueryRecorder slowQueryRecorder) {
		this.properties = properties;
		this.client = client;
		this.metrics = metrics;
		this.slowQueryRecorder = slowQueryRecorder;
	}

	/**
	 * Runs one statement. {@code wait_end_of_query} makes ClickHouse report a limit hit as an error status and not as
	 * a response cut off halfway.
	 *
	 * @param sql the statement; values go in as query parameters, never into the text
	 * @param parameters its query parameters
	 * @param extraSettings further ClickHouse settings for this statement
	 * @return the result rows
	 * @throws ApiException 503 {@code query_unavailable} when ClickHouse fails or a limit is hit, 503
	 *                      {@code server_busy} when every query connection is in use
	 */
	public List<GenericRecord> run(String sql, Map<String, Object> parameters, Map<String, String> extraSettings) {
		QuerySettings settings = new QuerySettings()
			.serverSetting("max_execution_time", Long.toString(Math.max(1, properties.maxExecutionTime().toSeconds())))
			.serverSetting("max_memory_usage", Long.toString(properties.maxMemoryUsage()))
			.serverSetting("max_rows_to_read", Long.toString(properties.maxRowsToRead()))
			.serverSetting("wait_end_of_query", "1");
		extraSettings.forEach(settings::serverSetting);
		Timer.Sample sample = metrics.start();
		long startedAtNanos = System.nanoTime();
		try {
			List<GenericRecord> records = client.queryAll(sql, parameters, settings);
			metrics.stop(sample, ClickHouseMetrics.QUERY, true);
			slowQueryRecorder.record(sql, parameters, Duration.ofNanos(System.nanoTime() - startedAtNanos));
			return records;
		} catch (RuntimeException exception) {
			metrics.stop(sample, ClickHouseMetrics.QUERY, false);
			if (ClickHouseFailures.isPoolExhausted(exception)) {
				LOGGER.warn("ClickHouse query pool exhausted");
				throw ApiException.serverBusy(exception);
			}
			LOGGER.error("ClickHouse query failed", exception);
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "query_unavailable",
				"The query could not be run. Try a shorter time range or try again", exception);
		}
	}
}
