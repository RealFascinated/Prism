package cc.fascinated.prism.analytics.query.compiler.actor.presence;

import cc.fascinated.prism.common.time.UtcDays;

/**
 * What of the presence of actors a query reports: buckets that follow each other without gaps, and the peak of a range.
 * All instants are epoch milliseconds.
 *
 * @param from        the inclusive start of the range whose peak is reported
 * @param to          the exclusive end of that range, not after the horizon
 * @param horizon     the instant nothing is known after
 * @param bucketFrom  the start of the first bucket
 * @param bucketWidth the length of a bucket
 * @param bucketCount how many buckets there are
 */
public record PresenceWindow(long from, long to, long horizon, long bucketFrom, long bucketWidth, int bucketCount) {

	/**
	 * @return the first hour the window needs, in hours since the epoch
	 */
	public long firstHour() {
		return Math.floorDiv(Math.min(from, bucketFrom), UtcDays.HOUR_MILLIS);
	}

	/**
	 * @return the hour after the last one the window needs
	 */
	public long endHour() {
		return Math.ceilDiv(Math.min(horizon, Math.max(to, bucketFrom + bucketWidth * bucketCount)), UtcDays.HOUR_MILLIS);
	}

	/**
	 * @return the hour that holds the last known instant, whose level is the current one
	 */
	public long lastHour() {
		return Math.floorDiv(horizon - 1, UtcDays.HOUR_MILLIS);
	}

	/**
	 * Tells whether an hour needs every change in it, because something reported begins or ends inside: the range, a
	 * bucket, or what is known.
	 *
	 * @param hour the hour since the epoch
	 */
	public boolean isCut(long hour) {
		return bucketFrom % UtcDays.HOUR_MILLIS != 0 || bucketWidth % UtcDays.HOUR_MILLIS != 0
			|| hour == lastHour() || isInside(hour, from) || isInside(hour, to);
	}

	private static boolean isInside(long hour, long instant) {
		return instant % UtcDays.HOUR_MILLIS != 0 && Math.floorDiv(instant, UtcDays.HOUR_MILLIS) == hour;
	}
}
