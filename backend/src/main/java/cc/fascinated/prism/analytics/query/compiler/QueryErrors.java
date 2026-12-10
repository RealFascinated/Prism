package cc.fascinated.prism.analytics.query.compiler;

import cc.fascinated.prism.common.exception.ApiException;
import org.springframework.http.HttpStatus;

/**
 * The errors every query compiler raises.
 */
public final class QueryErrors {

	/**
	 * Builds the 400 for a query that cannot be accepted.
	 *
	 * @param message what to change in the query
	 * @return an {@code invalid_query} exception
	 */
	public static ApiException invalid(String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_query", message);
	}
}
