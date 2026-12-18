package cc.fascinated.prism.analytics.query.service;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseFailures;
import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseMetrics;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.platform.monitoring.SlowQueryRecorder;
import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseConfiguration;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.ClientException;
import org.springframework.beans.factory.annotation.Qualifier;
import com.clickhouse.client.api.query.QueryResponse;
import com.clickhouse.client.api.query.QuerySettings;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs read statements on ClickHouse under the per-query guardrails, so every read endpoint gets the same limits. A
 * statement slower than {@code prism.query.slow-threshold} is handed to the {@link SlowQueryRecorder}, which keeps
 * only its SQL template and never the parameter values.
 */
@Component
public class QueryRunner {

	private static final Logger LOGGER = LoggerFactory.getLogger(QueryRunner.class);
	private static final String QUERY_UNAVAILABLE = "query_unavailable";
	private static final String QUERY_DETAIL = "The query could not be run. Try a shorter time range or try again";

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
	 * @return every row the statement returned
	 * @throws ApiException 503 {@code query_unavailable} when ClickHouse fails or a limit is hit, 503
	 *                      {@code server_busy} when every query connection is in use
	 */
	public QueryResult<ClickHouseRow> run(String sql, Map<String, Object> parameters, Map<String, String> extraSettings) {
		QuerySettings settings = ClickHouseQuerySettings.guardrails(properties.maxExecutionTime(),
			properties.maxMemoryUsage(), properties.maxRowsToRead());
		extraSettings.forEach(settings::serverSetting);
		return execute(sql, parameters, settings);
	}

	/**
	 * Runs one compiled actor statement under the guardrails it was compiled with.
	 *
	 * @param statement the statement, whose parameters are bound and never spliced into its text
	 * @return every row the statement returned
	 * @throws ApiException 503 {@code query_unavailable} when ClickHouse fails or a limit is hit, 503
	 *                      {@code server_busy} when every query connection is in use
	 */
	public QueryResult<ClickHouseRow> run(ActorStatement statement) {
		return execute(statement.sql(), statement.parameters(), statement.settings());
	}

	/**
	 * Sends one statement with the given settings, reads the whole response and records its timing. The rows are read
	 * by {@link ClickHouseResultReader}, never through the client's map-per-row records.
	 *
	 * @param sql        the statement text
	 * @param parameters its query parameters
	 * @param settings   the guardrails and server settings the read runs under
	 * @return every row the statement returned
	 */
	private QueryResult<ClickHouseRow> execute(String sql, Map<String, Object> parameters, QuerySettings settings) {
		Timer.Sample sample = metrics.start();
		long startedAtNanos = System.nanoTime();
		try {
			QueryResult<ClickHouseRow> result = read(sql, parameters, settings);
			metrics.stop(sample, ClickHouseMetrics.QUERY, true);
			slowQueryRecorder.record(sql, parameters, Duration.ofNanos(System.nanoTime() - startedAtNanos));
			return result;
		} catch (RuntimeException exception) {
			metrics.stop(sample, ClickHouseMetrics.QUERY, false);
			throw ClickHouseFailures.toApiException(LOGGER, "ClickHouse query pool exhausted",
				"ClickHouse query failed", QUERY_UNAVAILABLE, QUERY_DETAIL, exception);
		}
	}

	/**
	 * Runs the statement and reads its response, wrapping a failure the way the client's own {@code queryAll} does so
	 * the cause chain the failure mapping inspects stays the same.
	 */
	@SuppressWarnings("try")
	private QueryResult<ClickHouseRow> read(String sql, Map<String, Object> parameters, QuerySettings settings) {
		try (QueryResponse response = client.query(sql, parameters, settings).get()) {
			return ClickHouseResultReader.read(response);
		} catch (ExecutionException exception) {
			throw new ClientException("Failed to get query response", exception.getCause());
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new ClientException("Failed to get query response", exception);
		} catch (Exception exception) {
			throw new ClientException("Failed to get query response", exception);
		}
	}
}
