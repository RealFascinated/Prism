package cc.fascinated.prism.analytics.query.service;

import cc.fascinated.prism.common.exception.ApiException;
import java.sql.ResultSetMetaData;
import java.util.HashMap;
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
	 * Runs one statement.
	 *
	 * @param sql        the statement; values go in as named parameters, never into the text
	 * @param parameters its named parameters
	 * @return the result rows
	 * @throws ApiException 503 {@code query_unavailable} when Postgres fails
	 */
	public List<QueryRow> run(String sql, Map<String, Object> parameters) {
		try {
			return jdbcTemplate.<QueryRow>query(sql, parameters, (resultSet, rowNumber) -> {
				ResultSetMetaData metadata = resultSet.getMetaData();
				Map<String, Object> values = new HashMap<>();
				for (int column = 1; column <= metadata.getColumnCount(); column++) {
					values.put(metadata.getColumnLabel(column), resultSet.getObject(column));
				}
				return new UsageRow(values);
			});
		} catch (RuntimeException exception) {
			LOGGER.error("Usage query failed", exception);
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "query_unavailable",
				"The query could not be run. Try a shorter time range or try again", exception);
		}
	}
}
