package cc.fascinated.prism.common.time;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RelativeTimesTests {

	private static final Instant NOW = Instant.parse("2026-03-01T12:00:00Z");

	@Test
	void resolvesNowAndOffsets() {
		assertThat(RelativeTimes.resolve("now", NOW)).isEqualTo(NOW);
		assertThat(RelativeTimes.resolve("now-30m", NOW)).isEqualTo(Instant.parse("2026-03-01T11:30:00Z"));
		assertThat(RelativeTimes.resolve("now-2h", NOW)).isEqualTo(Instant.parse("2026-03-01T10:00:00Z"));
		assertThat(RelativeTimes.resolve("now-1d", NOW)).isEqualTo(Instant.parse("2026-02-28T12:00:00Z"));
		assertThat(RelativeTimes.resolve("now-1w", NOW)).isEqualTo(Instant.parse("2026-02-22T12:00:00Z"));
	}

	@Test
	void parsesTimestamps() {
		assertThat(RelativeTimes.resolve("2026-01-01T00:00:00Z", NOW)).isEqualTo(Instant.parse("2026-01-01T00:00:00Z"));
	}

	@Test
	void rejectsOtherText() {
		assertThatThrownBy(() -> RelativeTimes.resolve("yesterday", NOW)).isInstanceOfSatisfying(ApiException.class,
			(exception) -> assertThat(exception.getCode()).isEqualTo("invalid_time"));
	}
}
