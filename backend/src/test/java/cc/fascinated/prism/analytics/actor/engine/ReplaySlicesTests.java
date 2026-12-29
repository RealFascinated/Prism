package cc.fascinated.prism.analytics.actor.engine;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ReplaySlicesTests {

	private static final long HOUR = TimeUnit.HOURS.toMillis(1);

	@Test
	void slicesFollowTheEventsAndLeaveNoGap() {
		TreeMap<Long, Long> events = new TreeMap<>();
		events.put(HOUR, 40L);
		events.put(2 * HOUR, 40L);
		events.put(5 * HOUR, 300L);
		events.put(6 * HOUR, 1L);
		events.put(9 * HOUR, 70L);

		assertThat(ReplaySlices.starts(HOUR + 7, 9 * HOUR + 5, events, 100))
			.containsExactly(HOUR + 7, 5 * HOUR, 5 * HOUR + HOUR / 3, 5 * HOUR + 2 * HOUR / 3, 6 * HOUR, 9 * HOUR + 5);
		assertThat(ReplaySlices.starts(3 * HOUR, 3 * HOUR, events, 100)).isEqualTo(List.of(3 * HOUR));
	}
}
