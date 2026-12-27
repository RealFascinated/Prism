package cc.fascinated.prism.analytics.query.service.execution;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The positions of a result's columns by name, resolved once per result and shared by all of its rows. When two
 * columns share a name the last one wins, as in the ClickHouse client's own lookup.
 */
final class ColumnPositions {

	private final Map<String, Integer> positions;

	ColumnPositions(List<String> names) {
		this.positions = HashMap.newHashMap(names.size());
		for (int position = 0; position < names.size(); position++) {
			positions.put(names.get(position), position);
		}
	}

	/**
	 * Finds the position of a column the result must have.
	 *
	 * @param name the column name
	 * @return its zero-based position
	 * @throws IllegalArgumentException when the result has no such column
	 */
	int require(String name) {
		Integer position = positions.get(name);
		if (position == null) {
			throw new IllegalArgumentException("The result has no column '" + name + "'");
		}
		return position;
	}

	/**
	 * Finds the position of a column the result may lack.
	 *
	 * @param name the column name
	 * @return its zero-based position, or -1 when the result has no such column
	 */
	int find(String name) {
		Integer position = positions.get(name);
		return position == null ? -1 : position;
	}
}
