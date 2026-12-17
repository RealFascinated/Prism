package cc.fascinated.prism.analytics.clickhouse.sql;

import cc.fascinated.prism.common.exception.ApiException;
import org.apache.hc.core5.http.ConnectionRequestTimeoutException;
import org.slf4j.Logger;
import org.springframework.http.HttpStatus;

/**
 * Maps a failed ClickHouse call to the answer the calling request gets: a call that never got a pooled connection
 * means the server is overloaded, while anything else means ClickHouse itself failed.
 */
public final class ClickHouseFailures {

	/**
	 * Tells whether a call failed because no pooled connection became free within the connection request timeout, as
	 * opposed to ClickHouse itself failing. The first means overload and is answered with {@code 503 server_busy}.
	 *
	 * @param failure what the client threw
	 * @return {@code true} when the connection pool was exhausted
	 */
	public static boolean isPoolExhausted(Throwable failure) {
		for (Throwable current = failure; current != null; current = current.getCause()) {
			if (current instanceof ConnectionRequestTimeoutException) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Logs a failed call against the caller's own logger and maps it to the failure the caller throws: {@code 503
	 * server_busy}, which asks for a retry, when the connection pool was exhausted, otherwise {@code 503} with the
	 * caller's stable code and detail.
	 *
	 * @param logger               the caller's logger
	 * @param poolExhaustedMessage the warning logged when every connection of the client was in use
	 * @param failedMessage        the error logged with the cause when ClickHouse itself failed
	 * @param code                 the stable code given to the caller when the failure was not pool exhaustion
	 * @param detail               the detail given to the caller when the failure was not pool exhaustion
	 * @param failure              what the client threw
	 * @return the failure to throw
	 */
	public static ApiException toApiException(Logger logger, String poolExhaustedMessage, String failedMessage,
		String code, String detail, Exception failure) {
		if (isPoolExhausted(failure)) {
			logger.warn(poolExhaustedMessage);
			return ApiException.serverBusy(failure);
		}
		logger.error(failedMessage, failure);
		return serviceUnavailable(code, detail, failure);
	}

	/**
	 * Builds the {@code 503} failure for a call ClickHouse failed to answer, keeping the caller's stable code and
	 * detail.
	 *
	 * @param code    the stable code
	 * @param detail  the detail given to the caller
	 * @param failure what the client threw
	 * @return the failure to throw
	 */
	public static ApiException serviceUnavailable(String code, String detail, Exception failure) {
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, code, detail, failure);
	}
}
