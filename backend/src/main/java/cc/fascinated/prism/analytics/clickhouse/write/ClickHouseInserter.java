package cc.fascinated.prism.analytics.clickhouse.write;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseMetrics;
import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseFailures;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.common.exception.ApiException;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.DataStreamWriter;
import com.clickhouse.client.api.insert.InsertResponse;
import com.clickhouse.client.api.insert.InsertSettings;
import com.clickhouse.data.ClickHouseFormat;
import io.micrometer.core.instrument.Timer;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs one deduplicated {@code JSONEachRow} insert, the way every ingest table is written, so the settings and the
 * failure mapping exist once. Inserts go through ClickHouse's async buffer and are acknowledged before the flush;
 * {@link #insertDurably} is the exception that waits for the flush.
 */
@Component
public class ClickHouseInserter {

	private static final Logger LOGGER = LoggerFactory.getLogger(ClickHouseInserter.class);
	private static final long INSERT_TIMEOUT_SECONDS = 30;

	private static final long ASYNC_INSERT_MAX_DATA_SIZE_BYTES = 10L * 1024 * 1024;
	private static final long ASYNC_INSERT_MAX_QUERY_NUMBER = 10_000;
	private static final String DURABLE_INSERT_BUSY_TIMEOUT_MILLIS = "25";
	private static final String INGEST_UNAVAILABLE = "ingest_unavailable";
	private static final String INGEST_DETAIL = "The data could not be saved. Try again with the same batch_id.";

	private final Client client;
	private final ClickHouseMetrics metrics;
	private final String asyncInsertBusyTimeoutMillis;

	public ClickHouseInserter(Client client, ClickHouseMetrics metrics, ClickHouseProperties properties) {
		this.client = client;
		this.metrics = metrics;
		this.asyncInsertBusyTimeoutMillis = Long.toString(properties.asyncInsertBusyTimeout().toMillis());
	}

	/**
	 * Hands the rows to ClickHouse's async insert buffer and returns as soon as it has accepted them, before they are
	 * written; ClickHouse flushes them up to the busy timeout later, so a crash can lose that much accepted data and a
	 * failed flush is not reported to the caller. Replaying the same {@code deduplicationToken} into the same table is
	 * dropped by ClickHouse, which makes retries idempotent.
	 *
	 * @param table              the table to insert into
	 * @param body               {@code JSONEachRow} rows as UTF-8 bytes, never empty
	 * @param deduplicationToken value of {@code insert_deduplication_token}
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the insert, 503
	 *                      {@code server_busy} when every ingest connection is in use
	 */
	public void insert(String table, byte[] body, String deduplicationToken) {
		execute(table, () -> client.insert(table, new ByteArrayInputStream(body), ClickHouseFormat.JSONEachRow,
			settings(deduplicationToken)));
	}

	/**
	 * Like {@link #insert}, for rows already encoded as {@code RowBinary}, which ClickHouse reads without parsing text.
	 * A {@code JSON} column is sent as its JSON text.
	 *
	 * @param table              the table to insert into
	 * @param columns            the columns the rows carry, in order
	 * @param rows               the encoded rows, never empty
	 * @param deduplicationToken value of {@code insert_deduplication_token}
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the insert, 503
	 *                      {@code server_busy} when every ingest connection is in use
	 */
	public void insertRowBinary(String table, List<String> columns, RowBinaryBuffer rows, String deduplicationToken) {
		DataStreamWriter writer = (output) -> output.write(rows.bytes(), 0, rows.length());
		execute(table, () -> client.insert(table, columns, writer, ClickHouseFormat.RowBinary,
			settings(deduplicationToken).serverSetting("input_format_binary_read_json_as_string", "1")));
	}

	/**
	 * Hands the rows to the async insert buffer and returns only after ClickHouse has flushed them into a part, so they
	 * are stored and visible to later queries when this returns. For small rows that later inserts and reads depend on.
	 * The buffer is held only for a short busy timeout, so concurrent requests still share a part instead of writing
	 * one each, at the cost of up to that timeout of latency. Deduplicated like {@link #insert}.
	 *
	 * @param table              the table to insert into
	 * @param body               {@code JSONEachRow} rows as UTF-8 bytes, never empty
	 * @param deduplicationToken value of {@code insert_deduplication_token}
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take or flush the insert, 503
	 *                      {@code server_busy} when every ingest connection is in use
	 */
	public void insertDurably(String table, byte[] body, String deduplicationToken) {
		execute(table, () -> client.insert(table, new ByteArrayInputStream(body), ClickHouseFormat.JSONEachRow,
			durableSettings(deduplicationToken)));
	}

	/**
	 * Flushes every row the async insert buffer has accepted into parts, and returns once that is done. Rows accepted
	 * before the call are stored and visible when it returns, so a deletion that runs after it cannot miss them.
	 *
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot flush the buffer
	 */
	public void flushAsyncInserts() {
		try {
			client.execute("SYSTEM FLUSH ASYNC INSERT QUEUE").join();
		} catch (Exception exception) {
			throw ClickHouseFailures.toApiException(LOGGER, "ClickHouse ingest pool exhausted",
				"Flushing the async insert buffer failed", INGEST_UNAVAILABLE, INGEST_DETAIL, exception);
		}
	}

	private void execute(String table, Supplier<CompletableFuture<InsertResponse>> insert) {
		Timer.Sample sample = metrics.start();
		try {
			insert.get().get(INSERT_TIMEOUT_SECONDS, TimeUnit.SECONDS).close();
			metrics.stop(sample, ClickHouseMetrics.INSERT, true);
		} catch (InterruptedException exception) {
			metrics.stop(sample, ClickHouseMetrics.INSERT, false);
			Thread.currentThread().interrupt();
			throw ClickHouseFailures.serviceUnavailable(INGEST_UNAVAILABLE, INGEST_DETAIL, exception);
		} catch (Exception exception) {
			metrics.stop(sample, ClickHouseMetrics.INSERT, false);
			throw ClickHouseFailures.toApiException(LOGGER, "ClickHouse ingest pool exhausted",
				"ClickHouse insert into " + table + " failed", INGEST_UNAVAILABLE,
				INGEST_DETAIL, exception);
		}
	}

	/**
	 * Builds the per-insert settings. The insert is acknowledged without waiting for the flush. The adaptive timeout is
	 * off so the buffer is held for the full busy timeout (ClickHouse otherwise shrinks it under low load, which flushes
	 * one part per request), and the flush happens at the timeout or once the buffer reaches the size or query-count cap,
	 * whichever comes first. The query-count cap is raised from ClickHouse's default (450), which would otherwise flush
	 * long before the timeout at a few requests per second.
	 */
	InsertSettings settings(String deduplicationToken) {
		return asyncSettings(deduplicationToken, "0", asyncInsertBusyTimeoutMillis);
	}

	InsertSettings durableSettings(String deduplicationToken) {
		return asyncSettings(deduplicationToken, "1", DURABLE_INSERT_BUSY_TIMEOUT_MILLIS);
	}

	private static InsertSettings asyncSettings(String deduplicationToken, String waitForAsyncInsert,
		String busyTimeoutMillis) {
		return new InsertSettings()
			.serverSetting("log_comment", ClickHouseQuerySettings.INGEST_LOG_COMMENT)
			.serverSetting("async_insert", "1")
			.serverSetting("wait_for_async_insert", waitForAsyncInsert)
			.serverSetting("async_insert_use_adaptive_busy_timeout", "0")
			.serverSetting("async_insert_busy_timeout_ms", busyTimeoutMillis)
			.serverSetting("async_insert_max_data_size", Long.toString(ASYNC_INSERT_MAX_DATA_SIZE_BYTES))
			.serverSetting("async_insert_max_query_number", Long.toString(ASYNC_INSERT_MAX_QUERY_NUMBER))
			// Without this, ClickHouse ignores insert_deduplication_token for async inserts.
			.serverSetting("async_insert_deduplicate", "1")
			.serverSetting("deduplicate_blocks_in_dependent_materialized_views", "1")
			.serverSetting("insert_deduplication_token", deduplicationToken);
	}
}
