package cc.fascinated.prism.analytics.query.service;

import java.util.Map;
import java.util.Objects;

/**
 * A {@link QueryRow} over a Postgres row read into a map; a column without a value is {@code null}.
 */
record UsageRow(Map<String, Object> values) implements QueryRow {

	@Override
	public String getString(String column) {
		return Objects.toString(values.get(column), null);
	}

	@Override
	public long getLong(String column) {
		return ((Number) values.get(column)).longValue();
	}

	@Override
	public double getDouble(String column) {
		return ((Number) values.get(column)).doubleValue();
	}

	@Override
	public boolean hasValue(String column) {
		return values.get(column) != null;
	}
}
