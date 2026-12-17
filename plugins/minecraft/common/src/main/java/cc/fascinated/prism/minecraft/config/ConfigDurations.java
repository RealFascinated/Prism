package cc.fascinated.prism.minecraft.config;

import java.time.Duration;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads and writes durations in the config's short form: whole seconds ({@code 10s}) or whole minutes ({@code 1m}).
 * The short form keeps the file readable and lets the admin read each range at a glance.
 */
final class ConfigDurations {

	private static final Pattern FORM = Pattern.compile("([0-9]{1,6})([sm])");

	/**
	 * Parses a duration in the short form.
	 *
	 * @param text the value as written in the file
	 * @return the duration, or empty when the text is not in the short form
	 */
	static Optional<Duration> parse(String text) {
		Matcher matcher = FORM.matcher(text);
		if (!matcher.matches()) {
			return Optional.empty();
		}
		long amount = Long.parseLong(matcher.group(1));
		return Optional.of("m".equals(matcher.group(2)) ? Duration.ofMinutes(amount) : Duration.ofSeconds(amount));
	}

	/**
	 * Writes a duration in the short form: whole minutes as {@code 30m}, anything else as seconds.
	 *
	 * @param duration the duration to write
	 * @return the value as it appears in the file
	 */
	static String format(Duration duration) {
		long seconds = duration.toSeconds();
		return seconds % 60 == 0 && seconds > 0 ? (seconds / 60) + "m" : seconds + "s";
	}
}
