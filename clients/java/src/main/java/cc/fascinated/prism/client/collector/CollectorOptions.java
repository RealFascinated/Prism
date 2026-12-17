package cc.fascinated.prism.client.collector;

import java.time.Duration;
import java.util.Objects;

/**
 * How often a collector runs and how much it may publish.
 *
 * @param enabled false to keep the collector registered without running it
 * @param interval time between the starts of two rounds, 1 millisecond to 1 hour; a round that is still running is skipped
 * @param timeout longest wait for a round's snapshot, 1 millisecond to 1 hour; a late snapshot is discarded
 * @param seriesCap most gauges one round may publish, 1 to 1000; extra gauges are dropped and reported in the status
 */
public record CollectorOptions(boolean enabled, Duration interval, Duration timeout, int seriesCap) {

	private static final Duration MAX_DURATION = Duration.ofHours(1);
	private static final int MAX_SERIES_CAP = 1000;

	/**
	 * Checks the timings and the cap.
	 *
	 * @throws IllegalArgumentException when a duration is outside 1 millisecond to 1 hour or the cap is outside 1 to 1000
	 */
	public CollectorOptions {
		Objects.requireNonNull(interval, "interval");
		Objects.requireNonNull(timeout, "timeout");
		checkDuration(interval, "interval");
		checkDuration(timeout, "timeout");
		if (seriesCap < 1 || seriesCap > MAX_SERIES_CAP) {
			throw new IllegalArgumentException("seriesCap must be between 1 and " + MAX_SERIES_CAP);
		}
	}

	/**
	 * Enabled, every 10 seconds, a 5 second timeout and 100 gauges per round.
	 *
	 * @return the default options
	 */
	public static CollectorOptions defaults() {
		return new CollectorOptions(true, Duration.ofSeconds(10), Duration.ofSeconds(5), 100);
	}

	private static void checkDuration(Duration duration, String name) {
		if (duration.isNegative() || duration.isZero() || duration.compareTo(MAX_DURATION) > 0) {
			throw new IllegalArgumentException(name + " must be between 1 millisecond and 1 hour");
		}
	}
}
