package cc.fascinated.prism.analytics.query.compiler.shared;

/**
 * The resolved time range of a query.
 *
 * @param fromMillis start of the first bucket, epoch milliseconds; the exact start of the range for a table query
 * @param toMillis   end of the last bucket (exclusive), epoch milliseconds; the exact end of the range for a table query
 * @param interval   the bucket width; {@code null} for a table query
 */
public record QueryWindow(long fromMillis, long toMillis, QueryInterval interval) {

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
