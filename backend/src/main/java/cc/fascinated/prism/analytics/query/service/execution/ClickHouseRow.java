package cc.fascinated.prism.analytics.query.service.execution;

import com.clickhouse.client.api.ClientException;
import com.clickhouse.client.api.data_formats.internal.BinaryStreamReader;
import com.clickhouse.client.api.data_formats.internal.NumberConverter;
import com.clickhouse.client.api.internal.DataTypeConverter;
import com.clickhouse.client.api.query.NullValueException;
import java.util.List;

/**
 * One ClickHouse result row: the values the binary reader decoded, in column order, read through the header its
 * result shares. Conversions follow the ClickHouse client's own record: a number column reads as {@code long} only
 * when the value is exact, a null cannot be read as a number, and text is the client's rendering of the value.
 */
public final class ClickHouseRow implements QueryRow {

	private final ClickHouseColumns columns;
	private final Object[] values;

	ClickHouseRow(ClickHouseColumns columns, Object[] values) {
		this.columns = columns;
		this.values = values;
	}

	@Override
	public String getString(int column) {
		return DataTypeConverter.INSTANCE.convertToString(values[column], columns.column(column));
	}

	@Override
	public long getLong(int column) {
		return NumberConverter.toLong(number(column, "long"));
	}

	@Override
	public double getDouble(int column) {
		return NumberConverter.toDouble(number(column, "double"));
	}

	@Override
	public boolean hasValue(int column) {
		return column >= 0 && column < values.length && values[column] != null;
	}

	/**
	 * Reads an array column.
	 *
	 * @param column the position
	 * @return the elements, or {@code null} when the column is null
	 * @throws ClientException when the column is not an array
	 */
	public List<?> getList(int column) {
		Object value = values[column];
		if (value == null) {
			return null;
		}
		if (value instanceof BinaryStreamReader.ArrayValue array) {
			return array.asList();
		}
		if (value instanceof List<?> list) {
			return list;
		}
		throw new ClientException("Column is not of array type");
	}

	/**
	 * Reads an {@code Array(Int64)} column without a wrapper per element.
	 *
	 * @param column the position
	 * @return the elements
	 * @throws ClientException when the column is not an array of 64-bit integers
	 */
	public long[] getLongs(int column) {
		if (values[column] instanceof BinaryStreamReader.ArrayValue array && array.getArray() instanceof long[] longs) {
			return longs;
		}
		throw new ClientException("Column is not an array of 64-bit integers");
	}

	/**
	 * Reads an {@code Array(Float64)} column without a wrapper per element.
	 *
	 * @param column the position
	 * @return the elements
	 * @throws ClientException when the column is not an array of 64-bit floats
	 */
	public double[] getDoubles(int column) {
		if (values[column] instanceof BinaryStreamReader.ArrayValue array && array.getArray() instanceof double[] doubles) {
			return doubles;
		}
		throw new ClientException("Column is not an array of 64-bit floats");
	}

	@Override
	public String getString(String column) {
		return getString(columns.positions().require(column));
	}

	@Override
	public long getLong(String column) {
		return getLong(columns.positions().require(column));
	}

	@Override
	public double getDouble(String column) {
		return getDouble(columns.positions().require(column));
	}

	@Override
	public boolean hasValue(String column) {
		return hasValue(columns.positions().find(column));
	}

	public List<?> getList(String column) {
		return getList(columns.positions().require(column));
	}

	public long[] getLongs(String column) {
		return getLongs(columns.positions().require(column));
	}

	/**
	 * Returns a value that is read as a number, rejecting a null and a column whose type has no number reading.
	 *
	 * @param column     the position
	 * @param targetType the Java type asked for, named in the failure
	 * @return the non-null value
	 */
	private Object number(int column, String targetType) {
		if (!columns.numeric(column)) {
			throw new ClientException("Column '" + columns.column(column).getColumnName() + "' of type "
				+ columns.column(column).getDataType().name() + " cannot be converted to '" + targetType + "' value");
		}
		Object value = values[column];
		if (value == null) {
			throw new NullValueException("Column " + columns.column(column).getColumnName()
				+ " has null value and it cannot be cast to " + targetType);
		}
		return value;
	}
}
