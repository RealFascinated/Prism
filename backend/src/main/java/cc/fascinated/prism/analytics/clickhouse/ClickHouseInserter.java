package cc.fascinated.prism.analytics.clickhouse;

import cc.fascinated.prism.common.exception.ApiException;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.insert.InsertSettings;
import com.clickhouse.data.ClickHouseFormat;
import io.micrometer.core.instrument.Timer;
import java.io.ByteArrayInputStream;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Runs one async, waited, deduplicated {@code JSONEachRow} insert, the way every ingest table is written, so the
 * settings and the failure mapping exist once.
 */
@Component
public class ClickHouseInserter {

	private static final Logger LOGGER = LoggerFactory.getLogger(ClickHouseInserter.class);
	private static final long INSERT_TIMEOUT_SECONDS = 30;

	private static final long ASYNC_INSERT_MAX_DATA_SIZE_BYTES = 10L * 1024 * 1024;

	private final Client client;
	private final ClickHouseMetrics metrics;
	private final String asyncInsertBusyTimeoutMillis;

	public ClickHouseInserter(Client client, ClickHouseMetrics metrics, ClickHouseProperties properties) {
		this.client = client;
		this.metrics = metrics;
		this.asyncInsertBusyTimeoutMillis = Long.toString(properties.asyncInsertBusyTimeout().toMillis());
	}

	/**
	 * Inserts the rows and returns once ClickHouse has flushed the async insert. Replaying the same
	 * {@code deduplicationToken} into the same table is dropped by ClickHouse, which makes retries idempotent.
	 *
	 * @param table              the table to insert into
	 * @param body               {@code JSONEachRow} rows as UTF-8 bytes, never empty
	 * @param deduplicationToken value of {@code insert_deduplication_token}
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the insert, 503
	 *                      {@code server_busy} when every ingest connection is in use
	 */
	public void insert(String table, byte[] body, String deduplicationToken) {
		InsertSettings settings = settings(deduplicationToken);
		Timer.Sample sample = metrics.start();
		try {
			client.insert(table, new ByteArrayInputStream(body), ClickHouseFormat.JSONEachRow, settings)
				.get(INSERT_TIMEOUT_SECONDS, TimeUnit.SECONDS).close();
			metrics.stop(sample, ClickHouseMetrics.INSERT, true);
		} catch (InterruptedException exception) {
			metrics.stop(sample, ClickHouseMetrics.INSERT, false);
			Thread.currentThread().interrupt();
			throw unavailable(exception);
		} catch (Exception exception) {
			metrics.stop(sample, ClickHouseMetrics.INSERT, false);
			if (ClickHouseFailures.isPoolExhausted(exception)) {
				LOGGER.warn("ClickHouse ingest pool exhausted");
				throw ApiException.serverBusy(exception);
			}
			LOGGER.error("ClickHouse insert into {} failed", table, exception);
			throw unavailable(exception);
		}
	}

	/**
	 * Builds the per-insert settings. The adaptive timeout is off so every insert is held for the full busy timeout
	 * (ClickHouse otherwise shrinks it under low load, which flushes one part per request), and the flush happens at
	 * the timeout or once the buffer reaches the size cap, whichever comes first.
	 */
	InsertSettings settings(String deduplicationToken) {
		return new InsertSettings()
			.serverSetting("async_insert", "1")
			.serverSetting("wait_for_async_insert", "1")
			.serverSetting("async_insert_use_adaptive_busy_timeout", "0")
			.serverSetting("async_insert_busy_timeout_ms", asyncInsertBusyTimeoutMillis)
			.serverSetting("async_insert_max_data_size", Long.toString(ASYNC_INSERT_MAX_DATA_SIZE_BYTES))
			// Without this, ClickHouse ignores insert_deduplication_token for async inserts.
			.serverSetting("async_insert_deduplicate", "1")
			.serverSetting("deduplicate_blocks_in_dependent_materialized_views", "1")
			.serverSetting("insert_deduplication_token", deduplicationToken);
	}

	private static ApiException unavailable(Exception cause) {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ingest_unavailable",
			"The data could not be saved. Try again with the same batch_id.", cause);
	}
}
