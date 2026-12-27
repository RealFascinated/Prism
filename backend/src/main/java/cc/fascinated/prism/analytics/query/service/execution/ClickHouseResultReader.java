package cc.fascinated.prism.analytics.query.service.execution;

import com.clickhouse.client.api.data_formats.RowBinaryWithNamesAndTypesFormatReader;
import com.clickhouse.client.api.data_formats.internal.BinaryStreamReader;
import com.clickhouse.client.api.metadata.TableSchema;
import com.clickhouse.client.api.query.QueryResponse;
import com.clickhouse.data.ClickHouseFormat;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads a whole {@code RowBinaryWithNamesAndTypes} response into a {@link QueryResult}. The header is resolved once;
 * each row is decoded straight into its own value array, with no per-row map, record wrapper or copy, and the list is
 * sized from the row count ClickHouse reports once the query has finished ({@code wait_end_of_query}). The scratch
 * buffers for fixed-width numbers are reused across cells, which is safe because every decoded value copies them.
 */
@SuppressWarnings("try")
final class ClickHouseResultReader extends RowBinaryWithNamesAndTypesFormatReader {

	private static final int DEFAULT_CAPACITY = 16;

	private ClickHouseResultReader(QueryResponse response) {
		super(response.getInputStream(), response.getSettings(), new BinaryStreamReader.CachingByteBufferAllocator());
	}

	/**
	 * Reads every row of a response.
	 *
	 * @param response a response in {@code RowBinaryWithNamesAndTypes}; the caller closes it
	 * @return the rows; empty with no columns when the response has no header
	 * @throws IOException when the response cannot be read
	 */
	static QueryResult<ClickHouseRow> read(QueryResponse response) throws IOException {
		if (response.getFormat() != ClickHouseFormat.RowBinaryWithNamesAndTypes) {
			throw new IllegalStateException("Expected a RowBinaryWithNamesAndTypes response, got " + response.getFormat());
		}
		ClickHouseResultReader reader = new ClickHouseResultReader(response);
		TableSchema schema = reader.getSchema();
		ClickHouseColumns columns = schema == null ? ClickHouseColumns.NONE
			: new ClickHouseColumns(schema, reader.getConvertions());
		List<ClickHouseRow> rows = new ArrayList<>(capacity(response.getResultRows()));
		Object[] values = new Object[columns.width()];
		while (reader.readRecord(values)) {
			rows.add(new ClickHouseRow(columns, values));
			values = new Object[columns.width()];
		}
		return new QueryResult<>(columns.positions(), rows);
	}

	private static int capacity(long reportedRows) {
		return reportedRows > 0 && reportedRows < Integer.MAX_VALUE - 8 ? (int) reportedRows : DEFAULT_CAPACITY;
	}
}
