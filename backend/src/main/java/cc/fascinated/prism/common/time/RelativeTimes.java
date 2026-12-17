package cc.fascinated.prism.common.time;

import cc.fascinated.prism.common.exception.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/**
 * Reads the time syntax of a dashboard: {@code now}, {@code now-24h} (units m, h, d, w) or an RFC 3339 date and time.
 */
public final class RelativeTimes {

	private static final Pattern RELATIVE = Pattern.compile("now(?:-(\\d{1,6})([mhdw]))?");

	/**
	 * Resolves a time point to an instant.
	 *
	 * @param text the time point
	 * @param now the instant {@code now} stands for
	 * @return the instant
	 * @throws ApiException 400 {@code invalid_time} when the text is neither relative nor RFC 3339
	 */
	public static Instant resolve(String text, Instant now) {
		Matcher relative = RELATIVE.matcher(text);
		if (relative.matches()) {
			if (relative.group(1) == null) {
				return now;
			}
			long amount = Long.parseLong(relative.group(1));
			Duration unit = switch (relative.group(2)) {
				case "m" -> Duration.ofMinutes(1);
				case "h" -> Duration.ofHours(1);
				case "d" -> Duration.ofDays(1);
				case "w" -> Duration.ofDays(7);
			default -> throw new IllegalStateException("unit not covered by the time pattern: " + relative.group(2));
			};
			return now.minus(unit.multipliedBy(amount));
		}
		try {
			return Rfc3339.parse(text);
		} catch (DateTimeParseException invalid) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_time",
				text + " is not a time. Use now, now-24h (units m, h, d, w) or a date like 2026-01-31T12:00:00Z");
		}
	}
}
