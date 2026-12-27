package cc.fascinated.prism.analytics.query.service.execution;

import java.util.AbstractList;
import java.util.List;
import java.util.RandomAccess;

/**
 * The rows one statement returned, in order and read-only, with the column positions resolved once for the whole
 * result so a shaper can resolve each column before its loop and read every row by position.
 *
 * @param <R> the row type of the database that answered
 */
public final class QueryResult<R extends QueryRow> extends AbstractList<R> implements RandomAccess {

	private final ColumnPositions columns;
	private final List<R> rows;

	QueryResult(ColumnPositions columns, List<R> rows) {
		this.columns = columns;
		this.rows = rows;
	}

	/**
	 * @param <R> the row type
	 * @return a result with no rows and no columns, for an answer that runs no statement
	 */
	public static <R extends QueryRow> QueryResult<R> empty() {
		return new QueryResult<>(new ColumnPositions(List.of()), List.of());
	}

	/**
	 * Finds the position of a column the statement selects.
	 *
	 * @param name the column name
	 * @return its zero-based position in every row
	 * @throws IllegalArgumentException when the result has no such column
	 */
	public int column(String name) {
		return columns.require(name);
	}

	/**
	 * Finds the position of a column the statement may not select.
	 *
	 * @param name the column name
	 * @return its zero-based position, or -1, which every row reports as holding no value
	 */
	public int findColumn(String name) {
		return columns.find(name);
	}

	@Override
	public R get(int index) {
		return rows.get(index);
	}

	@Override
	public int size() {
		return rows.size();
	}
}
