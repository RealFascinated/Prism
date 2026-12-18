package cc.fascinated.prism.analytics.clickhouse.write;

/**
 * Rows already encoded in the wire format of their target table, ready to be written into an insert as they are.
 * Rows of one table in one format concatenate, so many requests' rows can share one insert without being re-encoded.
 *
 * @param bytes  the buffer holding the rows; only the first {@code length} bytes are meaningful
 * @param length how many bytes of {@code bytes} are rows
 * @param rows   how many rows those bytes hold
 */
public record EncodedRows(byte[] bytes, int length, int rows) {
}
