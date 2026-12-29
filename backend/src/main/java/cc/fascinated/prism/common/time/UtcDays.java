package cc.fascinated.prism.common.time;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * Converts calendar days to instants at UTC midnight. Stored windows and day buckets are UTC, so every day boundary
 * goes through here rather than repeating the zone at each call site.
 */
public final class UtcDays {

	/** The length of a UTC day, which has no daylight saving changes, in milliseconds. */
	public static final long DAY_MILLIS = 86_400_000L;

	public static final long HOUR_MILLIS = 3_600_000L;

	public static final int DAY_HOURS = 24;

	/**
	 * Returns the instant at which the given day starts in UTC.
	 *
	 * @param day the calendar day
	 * @return midnight UTC at the start of {@code day}
	 */
	public static Instant startOfDay(LocalDate day) {
		return day.atStartOfDay(ZoneOffset.UTC).toInstant();
	}

	/**
	 * Returns when the given day starts in UTC, in epoch milliseconds.
	 *
	 * @param day the calendar day
	 * @return midnight UTC at the start of {@code day}
	 */
	public static long startMillis(LocalDate day) {
		return day.toEpochDay() * DAY_MILLIS;
	}

	public static LocalDate min(LocalDate first, LocalDate second) {
		return first.isBefore(second) ? first : second;
	}

	public static LocalDate max(LocalDate first, LocalDate second) {
		return first.isAfter(second) ? first : second;
	}
}
