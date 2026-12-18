package cc.fascinated.prism.analytics.ingest.commit;

import cc.fascinated.prism.analytics.clickhouse.write.EncodedRows;
import java.util.EnumMap;
import java.util.Map;

/**
 * The rows one ingest request wants stored, already encoded, and the key that makes a retry of the request a replay.
 *
 * @param key  the batch the rows belong to
 * @param rows the encoded rows of each table the request writes; a table without rows is absent
 */
public record IngestBatch(BatchKey key, Map<CommitTable, EncodedRows> rows) {

	/**
	 * Creates a batch with no rows yet.
	 *
	 * @param key the batch key
	 * @return the empty batch, filled with {@link #rows()}
	 */
	public static IngestBatch of(BatchKey key) {
		return new IngestBatch(key, new EnumMap<>(CommitTable.class));
	}

	/**
	 * Adds the rows of a table, ignoring an empty chunk.
	 *
	 * @param table the table the rows belong to
	 * @param rows  the encoded rows
	 * @return this batch
	 */
	public IngestBatch with(CommitTable table, EncodedRows rows) {
		if (rows.rows() > 0) {
			this.rows.put(table, rows);
		}
		return this;
	}

	/**
	 * The bytes the batch holds in the queue.
	 *
	 * @return the encoded size of every table
	 */
	public int bytes() {
		int total = 0;
		for (EncodedRows chunk : rows.values()) {
			total += chunk.length();
		}
		return total;
	}
}
