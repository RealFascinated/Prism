package cc.fascinated.prism.common.time;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * Converts calendar days to instants at UTC midnight. Stored windows and day buckets are UTC, so every day boundary
 * goes through here rather than repeating the zone at each call site.
 */
public final class UtcDays {

	/**
	 * Returns the instant at which the given day starts in UTC.
	 *
	 * @param day the calendar day
	 * @return midnight UTC at the start of {@code day}
	 */
	public static Instant startOfDay(LocalDate day) {
		return day.atStartOfDay(ZoneOffset.UTC).toInstant();
	}

	public static LocalDate min(LocalDate first, LocalDate second) {
		return first.isBefore(second) ? first : second;
	}

	public static LocalDate max(LocalDate first, LocalDate second) {
		return first.isAfter(second) ? first : second;
	}
}
