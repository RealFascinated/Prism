package cc.fascinated.prism.analytics.ingest.commit;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseFailures;
import cc.fascinated.prism.analytics.clickhouse.write.ClickHouseInserter;
import cc.fascinated.prism.analytics.clickhouse.write.EncodedRows;
import cc.fascinated.prism.analytics.clickhouse.write.RowBinaryBuffer;
import cc.fascinated.prism.common.exception.ApiException;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import com.clickhouse.data.ClickHouseFormat;
import java.math.BigInteger;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Remembers which tables already hold each ingest batch, in {@code ingest_batches}, so a retried batch is stored once
 * however its requests were grouped, whichever generation of a table took the first attempt, and whichever tables the
 * first attempt got to before it failed. ClickHouse's own insert deduplication cannot do this: it is per table, lost when
 * the {@code events} table is swapped, and blind to a different grouping of the same rows.
 * <p>
 * A group writes its data first and the ledger after, so a crash in between stores the data again on a retry rather
 * than losing it.
 */
@Component
public class IngestLedger {

	private static final Logger LOGGER = LoggerFactory.getLogger(IngestLedger.class);
	private static final String TABLE = "ingest_batches";
	private static final List<String> COLUMNS = List.of("batch_key", "tables");
	private static final String LOOKUP = "SELECT toString(batch_key) AS key, groupBitOr(tables) AS tables "
		+ "FROM " + TABLE + " WHERE batch_key IN {keys:Array(UInt128)} GROUP BY batch_key";

	private final Client client;
	private final ClickHouseInserter inserter;

	public IngestLedger(Client client, ClickHouseInserter inserter) {
		this.client = client;
		this.inserter = inserter;
	}

	/**
	 * Looks up what the given batches have stored already.
	 *
	 * @param keys the batches of a group
	 * @return the {@link CommitTable#bit() table bits} stored for each batch that has any
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot answer, 503 {@code server_busy} when
	 *                      every ingest connection is in use
	 */
	public Map<BatchKey, Integer> lookup(Collection<BatchKey> keys) {
		List<BigInteger> numbers = keys.stream().map(BatchKey::toBigInteger).toList();
		Map<BatchKey, Integer> stored = new HashMap<>();
		try {
			for (GenericRecord row : client.queryAll(LOOKUP, Map.of("keys", numbers))) {
				stored.put(BatchKey.of(new BigInteger(row.getString("key"))), row.getInteger("tables"));
			}
		} catch (Exception exception) {
			throw ClickHouseFailures.toApiException(LOGGER, "ClickHouse ingest pool exhausted",
				"ClickHouse ingest ledger lookup failed", "ingest_unavailable",
				"The data could not be saved. Try again with the same batch_id.", exception);
		}
		return stored;
	}

	/**
	 * Records that the tables in {@code tables} now hold the batch.
	 *
	 * @param stored the {@link CommitTable#bit() table bits} each batch gained, never zero
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the insert
	 */
	public void record(Map<BatchKey, Integer> stored) {
		RowBinaryBuffer rows = new RowBinaryBuffer(stored.size() * 17);
		for (Map.Entry<BatchKey, Integer> entry : stored.entrySet()) {
			rows.writeInt64(entry.getKey().low());
			rows.writeInt64(entry.getKey().high());
			rows.writeByte(entry.getValue());
		}
		inserter.insertGroup(TABLE, ClickHouseFormat.RowBinary, COLUMNS,
			List.of(new EncodedRows(rows.bytes(), rows.length(), stored.size())), "");
	}
}
