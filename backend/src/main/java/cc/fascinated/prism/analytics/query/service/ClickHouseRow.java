package cc.fascinated.prism.analytics.query.service;

import com.clickhouse.client.api.query.GenericRecord;

/**
 * A {@link QueryRow} over a ClickHouse record.
 */
record ClickHouseRow(GenericRecord record) implements QueryRow {

	@Override
	public String getString(String column) {
		return record.getString(column);
	}

	@Override
	public long getLong(String column) {
		return record.getLong(column);
	}

	@Override
	public double getDouble(String column) {
		return record.getDouble(column);
	}

	@Override
	public boolean hasValue(String column) {
		return record.hasValue(column);
	}
}
