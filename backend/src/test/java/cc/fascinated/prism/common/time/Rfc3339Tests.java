package cc.fascinated.prism.common.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class Rfc3339Tests {

	private static final String ALPHABET = "0123456789-+:.TtZz /٠aA";
	private static final List<String> TEMPLATES = List.of("2026-03-04T10:00:00Z", "2026-03-04T10:00:00.5Z",
		"2026-03-04T10:00:00.123456789Z", "2026-03-04T10:00:00+02:00", "2026-03-04T23:59:59.999-05:30",
		"2024-02-29T00:00:00Z", "0001-01-01T00:00:00Z", "9999-12-31T23:59:59.999999999+18:00");

	@Test
	void acceptsEverythingTheJdkOffsetDateTimeParserAccepts() {
		for (String text : List.of("2026-03-04T10:00:00Z", "2026-03-04T10:00:00.5Z", "2026-03-04T10:00:00.123456789Z",
			"2026-03-04T10:00:00+02:00", "2026-03-04T23:59:59-05:30", "2024-02-29t00:00:00z", "2026-03-04T10:00Z",
			"2026-03-04T10:00:00+02:00:30", "2026-03-04T10:00:00.Z", "+12345-03-04T10:00:00Z")) {
			assertThat(Rfc3339.parse(text)).as(text).isEqualTo(OffsetDateTime.parse(text).toInstant());
		}
	}

	@Test
	void parsesFractionsToNanoseconds() {
		assertThat(Rfc3339.parse("2026-01-01T00:00:00.25Z")).isEqualTo(Instant.parse("2026-01-01T00:00:00.250Z"));
	}

	@Test
	void rejectsWhatTheJdkOffsetDateTimeParserRejects() {
		for (String text : List.of("", "2026-03-04", "2026-03-04T10:00:00", "2026-13-04T10:00:00Z",
			"2026-02-30T10:00:00Z", "2026-03-04T10:00:60Z", "2026-03-04T24:00:00Z", "2026-03-04T10:00:00+0200",
			"2026-03-04T10:00:00.1234567890Z", "2026-03-04T10:00:00+19:00", "2026-03-04 10:00:00Z",
			"2026-03-04T10:00:00Zjunk", "abcd-ef-ghTij:kl:mnZ")) {
			assertThatThrownBy(() -> OffsetDateTime.parse(text)).as(text).isInstanceOf(DateTimeParseException.class);
			assertThatThrownBy(() -> Rfc3339.parse(text)).as(text).isInstanceOf(DateTimeParseException.class);
		}
	}

	@Test
	void agreesWithTheJdkOnEveryValueOfEachField() {
		for (int value = 0; value < 100; value++) {
			String field = String.format("%02d", value);
			assertSameAsJdk("2026-" + field + "-04T10:00:00Z");
			assertSameAsJdk("2026-03-" + field + "T10:00:00Z");
			assertSameAsJdk("2026-03-04T" + field + ":00:00Z");
			assertSameAsJdk("2026-03-04T10:" + field + ":00Z");
			assertSameAsJdk("2026-03-04T10:00:" + field + "Z");
			assertSameAsJdk("2026-03-04T10:00:00+" + field + ":00");
			assertSameAsJdk("2026-03-04T10:00:00-00:" + field);
			assertSameAsJdk("2026-02-" + field + "T10:00:00Z");
			assertSameAsJdk("2024-02-" + field + "T10:00:00Z");
		}
		for (int year = 0; year < 10_000; year++) {
			assertSameAsJdk(String.format("%04d-02-29T00:00:00Z", year));
		}
		for (int digits = 0; digits <= 12; digits++) {
			assertSameAsJdk("2026-03-04T10:00:00." + "123456789012".substring(0, digits) + "Z");
		}
	}

	@Test
	void agreesWithTheJdkOnAGeneratedCorpusOfValidAndMutatedTimestamps() {
		Random random = new Random(20261210L);
		for (int round = 0; round < 400_000; round++) {
			StringBuilder text = new StringBuilder(TEMPLATES.get(random.nextInt(TEMPLATES.size())));
			int mutations = random.nextInt(4);
			for (int mutation = 0; mutation < mutations; mutation++) {
				int position = random.nextInt(text.length() + 1);
				switch (random.nextInt(4)) {
					case 0 -> text.insert(position, ALPHABET.charAt(random.nextInt(ALPHABET.length())));
					case 1 -> {
						if (position < text.length()) {
							text.setCharAt(position, ALPHABET.charAt(random.nextInt(ALPHABET.length())));
						}
					}
					case 2 -> {
						if (position < text.length()) {
							text.deleteCharAt(position);
						}
					}
					default -> text.setLength(position);
				}
			}
			assertSameAsJdk(text.toString());
		}
	}

	private static void assertSameAsJdk(String text) {
		Instant expected = null;
		try {
			expected = Rfc3339.parseWithJdk(text);
		} catch (DateTimeParseException exception) {
			assertThatThrownBy(() -> Rfc3339.parse(text)).as(text).isInstanceOf(DateTimeParseException.class);
		}
		if (expected != null) {
			assertThat(Rfc3339.parse(text)).as(text).isEqualTo(expected);
		}
	}
}
