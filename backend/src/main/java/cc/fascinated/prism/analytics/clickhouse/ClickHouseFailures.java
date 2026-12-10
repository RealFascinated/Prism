package cc.fascinated.prism.analytics.clickhouse;

import org.apache.hc.core5.http.ConnectionRequestTimeoutException;

/**
 * Classifies failures of the ClickHouse client.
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
}
