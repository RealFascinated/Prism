package cc.fascinated.prism.analytics.query.compiler.shared;

import java.util.Arrays;

/** The time unit a {@link Aggregation#RATE} counts per: a rate of 5 per {@code 1m} is 5 events a minute. */
public enum RatePer implements WireNamed {

	SECOND("1s", 1),
	MINUTE("1m", 60),
	HOUR("1h", 3600),
	DAY("1d", 86400);

	private static final String NOW_SECONDS = "toInt64(toUnixTimestamp(now()))";

	private final String wireName;
	private final long seconds;

	RatePer(String wireName, long seconds) {
		this.wireName = wireName;
		this.seconds = seconds;
	}

	@Override
	public String wireName() {
		return wireName;
	}

	public long seconds() {
		return seconds;
	}

	/**
	 * Checks {@code per}: it is required for a rate and meaningless for any other aggregation.
	 *
	 * @param aggregation the aggregation it belongs to
	 * @param per         the unit from the request, or {@code null}
	 * @param fieldName   the request field, for the error message
	 * @return the unit of a rate, or {@code null} for another aggregation
	 */
	public static RatePer require(Aggregation aggregation, String per, String fieldName) {
		if (aggregation != Aggregation.RATE) {
			if (per != null) {
				throw QueryErrors.invalid(fieldName + " can only be used with rate");
			}
			return null;
		}
		if (per == null) {
			throw QueryErrors.invalid(fieldName + " is required for rate: " + unitNames());
		}
		return WireNamed.parse(RatePer.class, per, fieldName);
	}

	/**
	 * The units as a request error lists them, such as {@code 1s, 1m, 1h or 1d}.
	 */
	private static String unitNames() {
		return Aggregation.renderWireNames(Arrays.stream(values()).map(WireNamed::wireName).toList(), "or");
	}

	/**
	 * Scales a count taken over a window to a rate. The numbers are server-derived constants, never request text.
	 *
	 * @param countExpression   the SQL expression of the count
	 * @param secondsExpression the SQL expression of the seconds the count covers, from {@link #bucketSeconds} or
	 *                          {@link #windowSeconds}
	 * @return the SQL expression of the count per unit
	 */
	public String scale(String countExpression, String secondsExpression) {
		return "(" + countExpression + " * " + seconds + " / " + secondsExpression + ")";
	}

	/**
	 * The seconds of a bucket that have elapsed. A bucket that ends after now is still filling, so its count covers
	 * only the time so far and dividing by the whole bucket would understate the rate; at least one second, so a
	 * bucket that has just opened does not divide by zero.
	 *
	 * @param bucketStartExpression the SQL expression of the bucket start, epoch seconds
	 * @param stepSeconds           the bucket width
	 * @return the SQL expression of the elapsed seconds
	 */
	public static String bucketSeconds(String bucketStartExpression, long stepSeconds) {
		return "least(" + stepSeconds + ", greatest(1, " + NOW_SECONDS + " - toInt64(" + bucketStartExpression + ")))";
	}

	/**
	 * The seconds of a table query's range that have elapsed, for the same reason as {@link #bucketSeconds}: a range
	 * that ends in the future only has data up to now.
	 *
	 * @param fromEpoch start of the range, epoch seconds
	 * @param toEpoch   end of the range, epoch seconds
	 * @return the SQL expression of the elapsed seconds
	 */
	public static String windowSeconds(long fromEpoch, long toEpoch) {
		return "greatest(1, least(" + toEpoch + ", " + NOW_SECONDS + ") - " + fromEpoch + ")";
	}
}
