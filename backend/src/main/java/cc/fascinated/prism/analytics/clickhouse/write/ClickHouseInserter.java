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
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Runs every insert the application sends to ClickHouse, so the settings, the timeout and the failure mapping exist
 * once. {@link #insertGroup} writes the ingest tables as one synchronous block and returns when the rows are stored;
 * {@link #insertDurably} goes through ClickHouse's short async buffer for small rows that many callers write, and
 * {@link #insertBuffered} through its long one for rows that may be acknowledged before they are stored.
 */
@Component
public class ClickHouseInserter {

	private static final Logger LOGGER = LoggerFactory.getLogger(ClickHouseInserter.class);

	private static final String DURABLE_INSERT_BUSY_TIMEOUT_MILLIS = "25";
	private static final String BUFFERED_INSERT_MAX_QUERY_NUMBER = "100000";
	private static final String INGEST_UNAVAILABLE = "ingest_unavailable";
	private static final String INGEST_DETAIL = "The data could not be saved. Try again with the same batch_id.";

	private final Client client;
	private final ClickHouseMetrics metrics;
	private final Duration insertTimeout;
	private final String bufferedBusyTimeoutMillis;
	private final String bufferedMaxDataSizeBytes;

	public ClickHouseInserter(Client client, ClickHouseMetrics metrics, ClickHouseProperties properties) {
		this.client = client;
		this.metrics = metrics;
		this.insertTimeout = properties.insertTimeout();
		this.bufferedBusyTimeoutMillis = Long.toString(properties.bufferedInsertBusyTimeout().toMillis());
		this.bufferedMaxDataSizeBytes = Long.toString(properties.bufferedInsertMaxDataSize().toBytes());
	}

	/**
	 * Writes the rows of several requests into a table as one block in one synchronous insert, and returns when
	 * ClickHouse has stored them and refreshed the tables that depend on it. Replaying the same
	 * {@code deduplicationToken} into the same table, also after the first attempt failed half way, stores nothing
	 * twice, in the dependent tables too.
	 *
	 * @param table              the table to insert into
	 * @param format             the encoding of every chunk
	 * @param columns            the columns the rows carry, in order, for {@code RowBinary}; ignored for text formats
	 * @param chunks             the rows of each request, at least one
	 * @param deduplicationToken value of {@code insert_deduplication_token}; empty for the default content check
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the insert, 503
	 *                      {@code server_busy} when every ingest connection is in use
	 */
	public void insertGroup(String table, ClickHouseFormat format, List<String> columns, List<EncodedRows> chunks,
		String deduplicationToken) {
		DataStreamWriter writer = (output) -> {
			for (EncodedRows chunk : chunks) {
				output.write(chunk.bytes(), 0, chunk.length());
			}
		};
		InsertSettings settings = settings(deduplicationToken);
		if (format == ClickHouseFormat.RowBinary) {
			settings.serverSetting("input_format_binary_read_json_as_string", "1");
		}
		execute(table, settings, (insertSettings) -> client.insert(table, columns, writer, format, insertSettings));
	}

	/**
	 * Hands the rows to the async insert buffer and returns only after ClickHouse has flushed them into a part, so they
	 * are stored and visible to later queries when this returns. For small rows that later inserts and reads depend on.
	 * The buffer is held only for a short busy timeout, so concurrent callers still share a part instead of writing
	 * one each, at the cost of up to that timeout of latency. Deduplicated like {@link #insertGroup}.
	 *
	 * @param table              the table to insert into
	 * @param body               {@code JSONEachRow} rows as UTF-8 bytes, never empty
	 * @param deduplicationToken value of {@code insert_deduplication_token}
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take or flush the insert, 503
	 *                      {@code server_busy} when every ingest connection is in use
	 */
	public void insertDurably(String table, byte[] body, String deduplicationToken) {
		InsertSettings settings = settings(deduplicationToken)
			.serverSetting("async_insert", "1")
			.serverSetting("wait_for_async_insert", "1")
			.serverSetting("async_insert_use_adaptive_busy_timeout", "0")
			.serverSetting("async_insert_busy_timeout_ms", DURABLE_INSERT_BUSY_TIMEOUT_MILLIS)
			.serverSetting("async_insert_deduplicate", "1");
		execute(table, settings, (insertSettings) -> client.insert(table, new ByteArrayInputStream(body),
			ClickHouseFormat.JSONEachRow, insertSettings));
	}

	/**
	 * Hands the rows to ClickHouse's async insert buffer and returns as soon as ClickHouse has accepted them, before they
	 * are written. ClickHouse holds the buffer of a table for the configured busy timeout, across every caller, and writes
	 * it as one part, so many small inserts cost one part (and one refresh of the dependent tables) instead of one each.
	 * A crash of ClickHouse can lose what is still buffered and a failed flush is not reported to the caller. Replaying the
	 * same {@code deduplicationToken} into the same table is dropped by ClickHouse, in the dependent tables too, also when
	 * the first attempt is still buffered.
	 *
	 * @param table              the table to insert into
	 * @param body               {@code JSONEachRow} rows as UTF-8 bytes, never empty
	 * @param deduplicationToken value of {@code insert_deduplication_token}
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the insert, 503
	 *                      {@code server_busy} when every ingest connection is in use
	 */
	public void insertBuffered(String table, byte[] body, String deduplicationToken) {
		InsertSettings settings = settings(deduplicationToken)
			.serverSetting("async_insert", "1")
			.serverSetting("wait_for_async_insert", "0")
			.serverSetting("async_insert_use_adaptive_busy_timeout", "0")
			.serverSetting("async_insert_busy_timeout_ms", bufferedBusyTimeoutMillis)
			.serverSetting("async_insert_max_data_size", bufferedMaxDataSizeBytes)
			.serverSetting("async_insert_max_query_number", BUFFERED_INSERT_MAX_QUERY_NUMBER)
			.serverSetting("async_insert_deduplicate", "1");
		execute(table, settings, (insertSettings) -> client.insert(table, new ByteArrayInputStream(body),
			ClickHouseFormat.JSONEachRow, insertSettings));
	}

	/**
	 * Runs one insert. The client runs it on the calling thread and gives up on ClickHouse's answer after the insert
	 * timeout, which closes the connection instead of returning it to the pool, so a response that ClickHouse sends late
	 * can never be read as the answer of a later request.
	 */
	private void execute(String table, InsertSettings settings, InsertCall call) {
		Timer.Sample sample = metrics.start();
		settings.setNetworkTimeout(insertTimeout.toMillis(), ChronoUnit.MILLIS);
		try {
			call.start(settings).get().close();
			metrics.stop(sample, ClickHouseMetrics.INSERT, true);
		} catch (InterruptedException exception) {
			metrics.stop(sample, ClickHouseMetrics.INSERT, false);
			Thread.currentThread().interrupt();
			throw ClickHouseFailures.serviceUnavailable(INGEST_UNAVAILABLE, INGEST_DETAIL, exception);
		} catch (Exception exception) {
			metrics.stop(sample, ClickHouseMetrics.INSERT, false);
			throw ClickHouseFailures.toApiException(LOGGER, "ClickHouse ingest pool exhausted",
				"ClickHouse insert into " + table + " failed", INGEST_UNAVAILABLE, INGEST_DETAIL, exception);
		}
	}

	private static InsertSettings settings(String deduplicationToken) {
		InsertSettings settings = new InsertSettings()
			.serverSetting("log_comment", ClickHouseQuerySettings.INGEST_LOG_COMMENT)
			.serverSetting("async_insert", "0")
			.serverSetting("deduplicate_blocks_in_dependent_materialized_views", "1");
		if (!deduplicationToken.isEmpty()) {
			settings.serverSetting("insert_deduplication_token", deduplicationToken);
		}
		return settings;
	}

	@FunctionalInterface
	private interface InsertCall {

		CompletableFuture<InsertResponse> start(InsertSettings settings);
	}
}
