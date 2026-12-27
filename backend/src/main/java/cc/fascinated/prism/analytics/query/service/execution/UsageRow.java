package cc.fascinated.prism.analytics.query.service.execution;

import java.util.Objects;

/**
 * A {@link QueryRow} over one Postgres row: its values in column order, read through the column positions its result
 * shares. A column without a value is {@code null}.
 */
final class UsageRow implements QueryRow {

	private final ColumnPositions columns;
	private final Object[] values;

	UsageRow(ColumnPositions columns, Object[] values) {
		this.columns = columns;
		this.values = values;
	}

	@Override
	public String getString(int column) {
		return Objects.toString(values[column], null);
	}

	@Override
	public long getLong(int column) {
		return ((Number) values[column]).longValue();
	}

	@Override
	public double getDouble(int column) {
		return ((Number) values[column]).doubleValue();
	}

	@Override
	public boolean hasValue(int column) {
		return column >= 0 && column < values.length && values[column] != null;
	}

	@Override
	public String getString(String column) {
		return getString(columns.require(column));
	}

	@Override
	public long getLong(String column) {
		return getLong(columns.require(column));
	}

	@Override
	public double getDouble(String column) {
		return getDouble(columns.require(column));
	}

	@Override
	public boolean hasValue(String column) {
		return hasValue(columns.find(column));
	}
}
