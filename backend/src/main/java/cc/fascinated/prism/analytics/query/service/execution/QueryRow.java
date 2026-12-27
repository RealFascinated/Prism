package cc.fascinated.prism.analytics.query.service.execution;

/**
 * One result row of a query, whichever database answered it, so the response is shaped in one place. A column is read
 * by its zero-based position, resolved once per result with {@link QueryResult#column}, or by name, which looks the
 * position up on every call and suits rows that are read once.
 */
public interface QueryRow {

	String getString(int column);

	long getLong(int column);

	double getDouble(int column);

	/**
	 * Tells whether a column holds a value.
	 *
	 * @param column the position; one outside the row, such as the -1 {@link QueryResult#findColumn} returns for a
	 *               column the result lacks, holds no value
	 * @return {@code false} for a null or a position outside the row
	 */
	boolean hasValue(int column);

	String getString(String column);

	long getLong(String column);

	double getDouble(String column);

	/**
	 * Tells whether a column holds a value.
	 *
	 * @param column the column name
	 * @return {@code false} for a null or a column the result lacks
	 */
	boolean hasValue(String column);
}
