package cc.fascinated.prism.common.time;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * The one parser for client timestamps, shared by every place that reads one so they all accept exactly the same
 * ISO-8601 offset date-times. The JDK formatter is the definition of what is valid; a hand-written scan only handles
 * the shape every SDK sends ({@code yyyy-MM-ddTHH:mm:ss}, an optional fraction of 1 to 9 digits and {@code Z} or
 * {@code +HH:MM}, upper-case, ASCII digits, offset up to 18:00), because the formatter was the largest single cost
 * of an ingest request. Anything else, including every input the scan finds out of range, goes to the JDK, so the
 * accepted set and the exceptions are the JDK's. {@code Rfc3339Tests} compares both over a generated corpus.
 */
public final class Rfc3339 {

	private static final int[] POWERS_OF_TEN = {1, 10, 100, 1_000, 10_000, 100_000, 1_000_000, 10_000_000, 100_000_000};
	private static final int MAX_OFFSET_SECONDS = 18 * 3600;

	/**
	 * Parses an ISO-8601 offset date-time such as {@code 2026-03-04T10:00:00.123+02:00}.
	 *
	 * @param text the timestamp
	 * @return the instant it denotes
	 * @throws DateTimeParseException when the text is not a valid offset date-time
	 */
	public static Instant parse(String text) {
		Instant instant = scan(text);
		return instant != null ? instant : parseWithJdk(text);
	}

	/**
	 * Parses with the JDK formatter alone; the reference the fast scan must agree with.
	 *
	 * @param text the timestamp
	 * @return the instant it denotes
	 * @throws DateTimeParseException when the text is not a valid offset date-time
	 */
	static Instant parseWithJdk(String text) {
		return DateTimeFormatter.ISO_OFFSET_DATE_TIME.parse(text, OffsetDateTime::from).toInstant();
	}

	/** Returns the instant of a text of the common shape, or null when the text is anything else. */
	private static Instant scan(String text) {
		int length = text.length();
		if (length < 20 || text.charAt(4) != '-' || text.charAt(7) != '-' || text.charAt(10) != 'T'
			|| text.charAt(13) != ':' || text.charAt(16) != ':') {
			return null;
		}
		int year = digits(text, 0, 4);
		int month = digits(text, 5, 2);
		int day = digits(text, 8, 2);
		int hour = digits(text, 11, 2);
		int minute = digits(text, 14, 2);
		int second = digits(text, 17, 2);
		if (year < 0 || month < 0 || day < 0 || hour < 0 || minute < 0 || second < 0 || hour > 23 || minute > 59
			|| second > 59) {
			return null;
		}
		int position = 19;
		int nanos = 0;
		if (text.charAt(position) == '.') {
			int start = ++position;
			while (position < length && position - start < 9 && isDigit(text.charAt(position))) {
				nanos = nanos * 10 + (text.charAt(position) - '0');
				position++;
			}
			int fractionDigits = position - start;
			if (fractionDigits == 0) {
				return null;
			}
			nanos *= POWERS_OF_TEN[9 - fractionDigits];
		}
		int offsetSeconds = scanOffset(text, position);
		if (offsetSeconds == Integer.MIN_VALUE) {
			return null;
		}
		try {
			long epochSecond = LocalDate.of(year, month, day).toEpochDay() * 86_400L + hour * 3600L + minute * 60L
				+ second - offsetSeconds;
			return Instant.ofEpochSecond(epochSecond, nanos);
		} catch (DateTimeException exception) {
			return null;
		}
	}

	/** Returns the offset in seconds, or {@link Integer#MIN_VALUE} when the rest of the text is not {@code Z} or {@code +HH:MM}. */
	private static int scanOffset(String text, int position) {
		int remaining = text.length() - position;
		if (remaining == 1 && text.charAt(position) == 'Z') {
			return 0;
		}
		char sign = remaining == 6 ? text.charAt(position) : 0;
		if ((sign != '+' && sign != '-') || text.charAt(position + 3) != ':') {
			return Integer.MIN_VALUE;
		}
		int hours = digits(text, position + 1, 2);
		int minutes = digits(text, position + 4, 2);
		if (hours < 0 || minutes < 0 || minutes > 59) {
			return Integer.MIN_VALUE;
		}
		int seconds = hours * 3600 + minutes * 60;
		if (seconds > MAX_OFFSET_SECONDS) {
			return Integer.MIN_VALUE;
		}
		return sign == '-' ? -seconds : seconds;
	}

	private static boolean isDigit(char character) {
		return character >= '0' && character <= '9';
	}

	private static int digits(String text, int start, int count) {
		int value = 0;
		for (int index = start; index < start + count; index++) {
			char character = text.charAt(index);
			if (!isDigit(character)) {
				return -1;
			}
			value = value * 10 + (character - '0');
		}
		return value;
	}
}
