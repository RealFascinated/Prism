package cc.fascinated.prism.common.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class Rfc3339Tests {

	@ParameterizedTest
	@ValueSource(strings = {"2026-03-04T10:00:00Z", "2026-03-04T10:00:00.5Z", "2026-03-04T10:00:00.123456789Z",
		"2026-03-04T10:00:00+02:00", "2026-03-04T23:59:59-05:30", "2024-02-29t00:00:00z", "2026-03-04T10:00Z",
		"2026-03-04T10:00:00+02:00:30", "2026-03-04T10:00:00.Z", "+12345-03-04T10:00:00Z",
		"", "2026-03-04", "2026-03-04T10:00:00", "2026-13-04T10:00:00Z", "2026-02-30T10:00:00Z",
		"2026-03-04T10:00:60Z", "2026-03-04T24:00:00Z", "2026-03-04T10:00:00+0200",
		"2026-03-04T10:00:00.1234567890Z", "2026-03-04T10:00:00+19:00", "2026-03-04 10:00:00Z",
		"2026-03-04T10:00:00Zjunk", "abcd-ef-ghTij:kl:mnZ"})
	void agreesWithTheJdkOnEdgeCases(String text) {
		assertSameAsJdk(text);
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
