package cc.fascinated.prism.minecraft.message;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

final class FormattingTest {

	private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

	@Test
	void testRelativeTimeUsesCompactUnitStyleAndRoundsToTwoUnits() {
		Assertions.assertEquals("just now", Formatting.relativeTime(NOW.minusMillis(999), NOW));
		Assertions.assertEquals("just now", Formatting.relativeTime(NOW.plusSeconds(1), NOW));
		Assertions.assertEquals("12s ago", Formatting.relativeTime(NOW.minusSeconds(12), NOW));
		Assertions.assertEquals("4m ago", Formatting.relativeTime(NOW.minus(Duration.ofMinutes(4)), NOW));
		Assertions.assertEquals("1h 5m ago", Formatting.relativeTime(NOW.minus(Duration.ofSeconds(3903)), NOW));
		Assertions.assertEquals("2h ago", Formatting.relativeTime(NOW.minus(Duration.ofHours(2)), NOW));
		Assertions.assertEquals("2d 3h ago", Formatting.relativeTime(NOW.minus(Duration.ofDays(2)).minus(Duration.ofHours(3)), NOW));
	}

	@Test
	void testTimestampKeepsSecondsPrecisionForTooltips() {
		Assertions.assertEquals("2026-12-18T21:32:12Z", Formatting.timestamp(Instant.parse("2026-12-18T21:32:12.418228733Z")));
	}

	@Test
	void testNumberGroupsThousands() {
		Assertions.assertEquals("12,345", Formatting.number(12345));
	}
}
