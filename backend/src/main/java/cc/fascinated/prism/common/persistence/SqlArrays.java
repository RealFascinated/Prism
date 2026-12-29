package cc.fascinated.prism.common.persistence;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.function.Function;

/**
 * Makes array parameters for statements that read or write many rows at once through {@code unnest}.
 */
public final class SqlArrays {

	/**
	 * @param statement the statement the array is a parameter of
	 * @param type      the type of the elements
	 * @param rows      the rows, in the order of the elements
	 * @param element   the element of a row; {@code null} is stored as no value
	 * @return the parameter
	 */
	public static <T> Array of(PreparedStatement statement, String type, List<T> rows, Function<T, Object> element)
		throws SQLException {
		Object[] elements = type.equals("bytea") ? new byte[rows.size()][] : new Object[rows.size()];
		for (int index = 0; index < elements.length; index++) {
			elements[index] = element.apply(rows.get(index));
		}
		return statement.getConnection().createArrayOf(type, elements);
	}
}
