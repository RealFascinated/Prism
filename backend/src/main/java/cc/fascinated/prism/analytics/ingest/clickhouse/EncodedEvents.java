package cc.fascinated.prism.analytics.ingest.clickhouse;

import cc.fascinated.prism.analytics.clickhouse.write.EncodedRows;

/**
 * Encoded rows of {@code events} whose ingest group is still blank, because a row is encoded by its request before the
 * request joins a group.
 *
 * @param rows the encoded rows
 * @param groupOffsets where the blank group of each row starts in the buffer
 */
public record EncodedEvents(EncodedRows rows, int[] groupOffsets) {

	/**
	 * Writes the group into every row. Rows that already carry a group are overwritten, so a batch can move to another
	 * group after its first one was refused.
	 *
	 * @param group the ingest group
	 */
	public void stamp(long group) {
		byte[] bytes = rows.bytes();
		for (int offset : groupOffsets) {
			for (int index = 0; index < Long.BYTES; index++) {
				bytes[offset + index] = (byte) (group >>> (index * Byte.SIZE));
			}
		}
	}
}
