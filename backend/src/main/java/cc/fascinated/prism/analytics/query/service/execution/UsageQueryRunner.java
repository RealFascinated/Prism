package cc.fascinated.prism.analytics.query.service.execution;

import cc.fascinated.prism.common.exception.ApiException;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Runs the statements of {@code source: usage} queries on Postgres, where the daily usage counters live.
 */
@Component
public class UsageQueryRunner {

	private static final Logger LOGGER = LoggerFactory.getLogger(UsageQueryRunner.class);

	private final NamedParameterJdbcTemplate jdbcTemplate;

	public UsageQueryRunner(NamedParameterJdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/**
	 * Runs one statement. The column labels are read once per result and every row is one value array.
	 *
	 * @param sql        the statement; values go in as named parameters, never into the text
	 * @param parameters its named parameters
	 * @return every row the statement returned
	 * @throws ApiException 503 {@code query_unavailable} when Postgres fails
	 */
	public QueryResult<UsageRow> run(String sql, Map<String, Object> parameters) {
		try {
			return jdbcTemplate.query(sql, parameters, UsageQueryRunner::read);
		} catch (RuntimeException exception) {
			LOGGER.error("Usage query failed", exception);
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "query_unavailable",
				"The query could not be run. Try a shorter time range or try again", exception);
		}
	}

	private static QueryResult<UsageRow> read(ResultSet resultSet) throws SQLException {
		ResultSetMetaData metadata = resultSet.getMetaData();
		int width = metadata.getColumnCount();
		List<String> labels = new ArrayList<>(width);
		for (int column = 1; column <= width; column++) {
			labels.add(metadata.getColumnLabel(column));
		}
		ColumnPositions columns = new ColumnPositions(labels);
		List<UsageRow> rows = new ArrayList<>();
		while (resultSet.next()) {
			Object[] values = new Object[width];
			for (int column = 0; column < width; column++) {
				values[column] = resultSet.getObject(column + 1);
			}
			rows.add(new UsageRow(columns, values));
		}
		return new QueryResult<>(columns, rows);
	}
}
