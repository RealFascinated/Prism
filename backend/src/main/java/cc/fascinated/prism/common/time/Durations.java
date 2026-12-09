package cc.fascinated.prism.common.time;

import java.time.Duration;

/**
 * Formats durations for people, such as the validity shown in an email.
 */
public final class Durations {

	/**
	 * Describes a duration in whole days when it is two or more full days, otherwise in whole hours.
	 *
	 * @param duration the duration, at least one hour
	 * @return for example {@code "1 hour"}, {@code "24 hours"} or {@code "7 days"}
	 */
	public static String describe(Duration duration) {
		long hours = duration.toHours();
		if (hours >= 48 && hours % 24 == 0) {
			return duration.toDays() + " days";
		}
		return hours == 1 ? "1 hour" : hours + " hours";
	}
}
