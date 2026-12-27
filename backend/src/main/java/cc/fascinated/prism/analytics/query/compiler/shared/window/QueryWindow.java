package cc.fascinated.prism.analytics.query.compiler.shared.window;

import cc.fascinated.prism.analytics.query.compiler.shared.model.QueryInterval;

/**
 * The resolved time range of a query.
 *
 * @param fromMillis start of the first bucket, epoch milliseconds; the exact start of the range for a table query
 * @param toMillis   end of the last bucket (exclusive), epoch milliseconds; the exact end of the range for a table query
 * @param interval   the bucket width; {@code null} for a table query
 * @param previous   the period of the same length that ends where this one starts, read by the same statement; {@code null}
 *                   when the query does not ask for it. It has the same interval, and may share one bucket with this window
 */
public record QueryWindow(long fromMillis, long toMillis, QueryInterval interval, QueryWindow previous) {

	public QueryWindow(long fromMillis, long toMillis, QueryInterval interval) {
		this(fromMillis, toMillis, interval, null);
	}

	/**
	 * Builds a bucketed window from whole-second bounds, which are the bucket edges of an aligned range.
	 *
	 * @param fromEpoch start of the first bucket, epoch seconds
	 * @param toEpoch   end of the last bucket (exclusive), epoch seconds
	 * @param interval  the bucket width
	 * @return the window in milliseconds
	 */
	static QueryWindow ofEpochSeconds(long fromEpoch, long toEpoch, QueryInterval interval) {
		return new QueryWindow(fromEpoch * 1000L, toEpoch * 1000L, interval);
	}

	/**
	 * @param previousWindow the period before this one
	 * @return this window that also reads {@code previousWindow}
	 */
	QueryWindow withPrevious(QueryWindow previousWindow) {
		return new QueryWindow(fromMillis, toMillis, interval, previousWindow);
	}

	/** @return where the statement starts reading: the start of the previous period when there is one */
	public long readFromMillis() {
		return previous == null ? fromMillis : Math.min(fromMillis, previous.fromMillis);
	}

	/** @return where the statement stops reading: the end of the later period */
	public long readToMillis() {
		return previous == null ? toMillis : Math.max(toMillis, previous.toMillis);
	}

	/**
	 * @return the start in whole epoch seconds, rounded down, which is what bucket arithmetic steps from
	 */
	public long fromEpoch() {
		return Math.floorDiv(fromMillis, 1000L);
	}

	/**
	 * @return the end in whole epoch seconds, rounded up so a sub-second end still covers its last second
	 */
	public long toEpoch() {
		return Math.ceilDiv(toMillis, 1000L);
	}
}
