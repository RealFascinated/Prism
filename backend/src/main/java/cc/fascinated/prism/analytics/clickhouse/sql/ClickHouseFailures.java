package cc.fascinated.prism.analytics.clickhouse.sql;

import cc.fascinated.prism.common.exception.ApiException;
import com.clickhouse.client.api.ServerException;
import java.util.Optional;
import java.util.Set;
import org.apache.hc.core5.http.ConnectionRequestTimeoutException;
import org.slf4j.Logger;
import org.springframework.http.HttpStatus;

/**
 * Maps a failed ClickHouse call to the answer the calling request gets: a call that never got a pooled connection
 * means the server is overloaded, while anything else means ClickHouse itself failed.
 */
public final class ClickHouseFailures {

	/**
	 * Server error codes that every row of an insert would meet, so inserting fewer rows cannot help: TIMEOUT_EXCEEDED
	 * (159), MEMORY_LIMIT_EXCEEDED (241), TABLE_IS_READ_ONLY (242), TOO_MANY_PARTS (252), TOO_MANY_SIMULTANEOUS_QUERIES
	 * (202), NETWORK_ERROR (210), SOCKET_TIMEOUT (209), NO_FREE_CONNECTION (203), QUERY_WAS_CANCELLED (394).
	 */
	private static final Set<Integer> SHARED_FAILURE_CODES = Set.of(159, 241, 242, 252, 202, 210, 209, 203, 394);

	private static final int NOTHING_TO_KILL = 785;

	public static final String INGEST_UNAVAILABLE = "ingest_unavailable";
	private static final String INGEST_DETAIL = "The data could not be saved. Try again with the same batch_id.";

	/**
	 * Tells whether a call failed because no pooled connection became free within the connection request timeout, as
	 * opposed to ClickHouse itself failing. The first means overload and is answered with {@code 503 server_busy}.
	 *
	 * @param failure what the client threw
	 * @return {@code true} when the connection pool was exhausted
	 */
	public static boolean isPoolExhausted(Throwable failure) {
		return findCause(failure, ConnectionRequestTimeoutException.class).isPresent();
	}

	/**
	 * Tells whether ClickHouse answered an insert with an error that may come from the rows themselves (a value it
	 * cannot parse or store), as opposed to a failure every row would meet: no answer at all, or an overload, a
	 * timeout or a read-only table. Only the first is worth retrying with fewer rows.
	 *
	 * @param failure what the client threw
	 * @return {@code true} when the server answered with an error that fewer rows could avoid
	 */
	public static boolean isRejectedData(Throwable failure) {
		return findCause(failure, ServerException.class)
			.filter((server) -> !SHARED_FAILURE_CODES.contains(server.getCode())).isPresent();
	}

	/**
	 * Tells whether a {@code KILL} found nothing that runs, which ClickHouse reports as an error since version 26.11.
	 *
	 * @param failure what the client threw
	 * @return {@code true} when there was nothing to end
	 */
	public static boolean isNothingToKill(Throwable failure) {
		return findCause(failure, ServerException.class).filter((server) -> server.getCode() == NOTHING_TO_KILL).isPresent();
	}

	private static <T extends Throwable> Optional<T> findCause(Throwable failure, Class<T> type) {
		for (Throwable current = failure; current != null; current = current.getCause()) {
			if (type.isInstance(current)) {
				return Optional.of(type.cast(current));
			}
		}
		return Optional.empty();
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
	 * Maps a failed ClickHouse call made while saving or checking an ingest batch. The client may retry the same batch
	 * with its {@code batch_id}, so the failure carries the ingest code and detail.
	 *
	 * @param logger        the caller's logger
	 * @param failedMessage the error logged with the cause when ClickHouse itself failed
	 * @param failure       what the client threw
	 * @return the failure to throw
	 */
	public static ApiException ingestUnavailable(Logger logger, String failedMessage, Exception failure) {
		return toApiException(logger, "ClickHouse ingest pool exhausted", failedMessage, INGEST_UNAVAILABLE,
			INGEST_DETAIL, failure);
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
