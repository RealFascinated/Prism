package cc.fascinated.prism.analytics.query.service.execution;

import com.clickhouse.client.api.metadata.TableSchema;
import com.clickhouse.data.ClickHouseColumn;
import java.util.List;
import java.util.Map;

/**
 * The columns of one ClickHouse result: names, types and positions read once from its header and shared by every
 * row, so no row repeats a lookup the whole result needs only once.
 */
final class ClickHouseColumns {

	static final ClickHouseColumns NONE = new ClickHouseColumns(List.of(), new boolean[0]);

	private final ClickHouseColumn[] columns;
	private final boolean[] numeric;
	private final ColumnPositions positions;

	/**
	 * @param schema      the header of the result
	 * @param conversions the client's number conversions per column, empty for a type that cannot be read as a
	 *                    number
	 */
	ClickHouseColumns(TableSchema schema, Map<?, ?>[] conversions) {
		this(schema.getColumns(), numeric(conversions));
	}

	/**
	 * @param columns the columns in result order
	 * @param numeric per column, whether its values can be read as a number
	 */
	ClickHouseColumns(List<ClickHouseColumn> columns, boolean[] numeric) {
		this.columns = columns.toArray(ClickHouseColumn.EMPTY_ARRAY);
		this.numeric = numeric;
		this.positions = new ColumnPositions(columns.stream().map(ClickHouseColumn::getColumnName).toList());
	}

	private static boolean[] numeric(Map<?, ?>[] conversions) {
		boolean[] numeric = new boolean[conversions.length];
		for (int position = 0; position < numeric.length; position++) {
			numeric[position] = !conversions[position].isEmpty();
		}
		return numeric;
	}

	int width() {
		return columns.length;
	}

	ClickHouseColumn column(int position) {
		return columns[position];
	}

	boolean numeric(int position) {
		return numeric[position];
	}

	ColumnPositions positions() {
		return positions;
	}
}
