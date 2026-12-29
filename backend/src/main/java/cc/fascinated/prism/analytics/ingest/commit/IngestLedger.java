package cc.fascinated.prism.analytics.ingest.commit;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseFailures;
import cc.fascinated.prism.analytics.clickhouse.write.ClickHouseInserter;
import cc.fascinated.prism.analytics.clickhouse.write.EncodedRows;
import cc.fascinated.prism.analytics.clickhouse.write.RowBinaryBuffer;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupLog.StoredGroup;
import cc.fascinated.prism.common.exception.ApiException;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.math.BigInteger;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Remembers every stored ingest batch for as long as a client may retry it, in {@code ingest_batches}, so a retry is
 * stored once however its requests were grouped. ClickHouse's own insert deduplication cannot do this: it is lost when
 * the {@code events} table is swapped, and blind to a different grouping of the same rows.
 */
@Component
public class IngestLedger {

	private static final Logger LOGGER = LoggerFactory.getLogger(IngestLedger.class);
	private static final String TABLE = "ingest_batches";
	private static final List<String> COLUMNS = List.of("batch_key", "tables", "digest");
	private static final int EVENTS_BIT = 1;
	private static final String LOOKUP = "SELECT toString(batch_key) AS key, max(digest) AS digest "
		+ "FROM " + TABLE + " WHERE batch_key IN {keys:Array(UInt128)} GROUP BY batch_key";

	private final Client client;
	private final ClickHouseInserter inserter;

	public IngestLedger(Client client, ClickHouseInserter inserter) {
		this.client = client;
		this.inserter = inserter;
	}

	/**
	 * Looks up which batches are stored already.
	 *
	 * @param keys the batches of a group
	 * @return the {@link BatchDigest} of each stored batch, 0 when it was stored before digests were kept
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot answer, 503 {@code server_busy} when
	 *                      every ingest connection is in use
	 */
	public Map<BatchKey, Long> lookup(Collection<BatchKey> keys) {
		List<BigInteger> numbers = keys.stream().map(BatchKey::toBigInteger).toList();
		Map<BatchKey, Long> stored = new HashMap<>();
		try {
			for (GenericRecord row : client.queryAll(LOOKUP, Map.of("keys", numbers))) {
				stored.put(BatchKey.of(new BigInteger(row.getString("key"))), row.getLong("digest"));
			}
		} catch (Exception exception) {
			throw ClickHouseFailures.ingestUnavailable(LOGGER, "ClickHouse ingest ledger lookup failed", exception);
		}
		return stored;
	}

	/**
	 * Records that the batches of groups are stored.
	 *
	 * @param groups the stored groups
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the insert
	 */
	public void record(List<StoredGroup> groups) {
		int batches = groups.stream().mapToInt((group) -> group.keys().size()).sum();
		RowBinaryBuffer rows = new RowBinaryBuffer(batches * 25);
		for (StoredGroup group : groups) {
			for (int index = 0; index < group.keys().size(); index++) {
				rows.writeInt64(group.keys().get(index).low());
				rows.writeInt64(group.keys().get(index).high());
				rows.writeByte(EVENTS_BIT);
				rows.writeInt64(group.digests().get(index));
			}
		}
		inserter.insertGroup(TABLE, COLUMNS, new EncodedRows(rows.bytes(), rows.length(), batches), "");
	}
}
