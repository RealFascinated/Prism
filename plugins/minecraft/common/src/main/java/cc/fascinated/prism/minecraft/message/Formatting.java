package cc.fascinated.prism.minecraft.message;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

/**
 * Formats the numbers and timestamps shown in plugin messages. Relative times follow the compact unit style and
 * two-unit rounding used across WildNetworkCore's time formatting: just the largest fitting unit, plus the next
 * smaller unit when it has a non-zero remainder.
 */
public final class Formatting {

	private static final FormattingUnit[] UNITS = {
		new FormattingUnit("y", Duration.ofDays(365).toMillis()),
		new FormattingUnit("mo", Duration.ofDays(30).toMillis()),
		new FormattingUnit("w", Duration.ofDays(7).toMillis()),
		new FormattingUnit("d", Duration.ofDays(1).toMillis()),
		new FormattingUnit("h", Duration.ofHours(1).toMillis()),
		new FormattingUnit("m", Duration.ofMinutes(1).toMillis()),
		new FormattingUnit("s", Duration.ofSeconds(1).toMillis()),
		new FormattingUnit("ms", 1L)
	};

	/**
	 * Formats how long ago a moment was, such as {@code 12s ago} or {@code 1h 5m ago}.
	 *
	 * @param at when it happened
	 * @param now the current time
	 * @return {@code just now} under one second or for a future moment, otherwise the elapsed time followed by {@code ago}
	 */
	public static String relativeTime(Instant at, Instant now) {
		if (!at.isBefore(now)) {
			return "just now";
		}
		long millis = Duration.between(at, now).toMillis();
		if (millis < 1000L) {
			return "just now";
		}
		return duration(millis) + " ago";
	}

	/**
	 * Formats an instant as an ISO-8601 timestamp with seconds precision, for tooltips.
	 *
	 * @param at the instant to format
	 * @return the timestamp without fractional seconds
	 */
	public static String timestamp(Instant at) {
		return DateTimeFormatter.ISO_INSTANT.format(at.truncatedTo(ChronoUnit.SECONDS));
	}

	/**
	 * Formats a count with thousands separators.
	 *
	 * @param value the count to format
	 * @return the grouped digits
	 */
	public static String number(long value) {
		return String.format(java.util.Locale.ROOT, "%,d", value);
	}

	private static String duration(long millis) {
		int primaryIndex = UNITS.length - 1;
		for (int index = 0; index < UNITS.length; index++) {
			if (millis >= UNITS[index].millis()) {
				primaryIndex = index;
				break;
			}
		}
		FormattingUnit primary = UNITS[primaryIndex];
		long primaryCount = millis / primary.millis();
		String result = primaryCount + primary.suffix();
		if (primaryIndex == UNITS.length - 1 || primaryIndex == UNITS.length - 2) {
			return result;
		}
		long remainder = millis % primary.millis();
		FormattingUnit next = UNITS[primaryIndex + 1];
		if (remainder >= next.millis()) {
			result += " " + remainder / next.millis() + next.suffix();
		}
		return result;
	}

	private record FormattingUnit(String suffix, long millis) {
	}
}
