package cc.fascinated.prism.analytics.query.service.execution;

import com.clickhouse.data.ClickHouseColumn;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Builds ClickHouse query results in memory, for tests that script a {@link QueryRunner} instead of querying a
 * database.
 */
public final class QueryResults {

	/**
	 * Builds a result whose rows hold a name in a {@code name} String column and a number in a {@code value} Float64
	 * column, the shape of the ClickHouse counter tables.
	 *
	 * @param values the value per name, one row each
	 * @return the rows in the map's iteration order
	 */
	public static QueryResult<ClickHouseRow> nameValues(Map<String, Double> values) {
		ClickHouseColumns columns = new ClickHouseColumns(
			List.of(ClickHouseColumn.of("name", "String"), ClickHouseColumn.of("value", "Float64")),
			new boolean[] {true, true});
		List<ClickHouseRow> rows = new ArrayList<>(values.size());
		values.forEach((name, value) -> rows.add(new ClickHouseRow(columns, new Object[] {name, value})));
		return new QueryResult<>(columns.positions(), rows);
	}
}
