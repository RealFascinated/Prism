package cc.fascinated.prism.platform.monitoring.collector;

import io.micrometer.core.instrument.AbstractTimer;
import io.micrometer.core.instrument.Clock;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import io.micrometer.core.instrument.distribution.pause.PauseDetector;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * An in-memory registry whose timers that are published as histograms also record every observation into a
 * {@link HistogramWindow} in milliseconds. It joins the application's composite registry, which feeds it the same
 * observations as the others. {@link #drain} hands the windows to the collector, which is what makes a distribution
 * recoverable where the count, mean and maximum of a timer are not. Its other meters behave like those of a plain
 * simple registry, so a composite meter can read from it whichever registry it asks first.
 */
public class HistogramMeterRegistry extends SimpleMeterRegistry {

	private static final double NANOS_PER_MILLI = 1_000_000.0;

	private final Set<String> timerNames;

	/**
	 * @param timerNames names of the timers to keep
	 */
	public HistogramMeterRegistry(Set<String> timerNames) {
		super(SimpleConfig.DEFAULT, Clock.SYSTEM);
		this.timerNames = Set.copyOf(timerNames);
	}

	/**
	 * Takes the observations recorded by every kept timer with the given name since the previous call.
	 *
	 * @param timerName the timer's name
	 * @return the non-empty windows by the meter id of the timer that recorded them
	 */
	Map<Meter.Id, HistogramWindow> drain(String timerName) {
		Map<Meter.Id, HistogramWindow> windows = new HashMap<>();
		for (Meter meter : find(timerName).meters()) {
			if (meter instanceof WindowedTimer timer) {
				HistogramWindow window = timer.window().drain();
				if (!window.isEmpty()) {
					windows.put(meter.getId(), window);
				}
			}
		}
		return windows;
	}

	@Override
	protected Timer newTimer(Meter.Id id, DistributionStatisticConfig distributionStatisticConfig,
		PauseDetector pauseDetector) {
		if (!timerNames.contains(id.getName())) {
			return super.newTimer(id, distributionStatisticConfig, pauseDetector);
		}
		return new WindowedTimer(id, clock, distributionStatisticConfig, pauseDetector, getBaseTimeUnit());
	}

	private static final class WindowedTimer extends AbstractTimer {

		private final HistogramWindow window = new HistogramWindow();
		private final AtomicLong count = new AtomicLong();
		private final LongAdder totalNanos = new LongAdder();
		private final AtomicLong maxNanos = new AtomicLong();

		WindowedTimer(Meter.Id id, Clock clock, DistributionStatisticConfig distributionStatisticConfig,
			PauseDetector pauseDetector, TimeUnit baseTimeUnit) {
			super(id, clock, distributionStatisticConfig, pauseDetector, baseTimeUnit, false);
		}

		HistogramWindow window() {
			return window;
		}

		@Override
		protected void recordNonNegative(long amount, TimeUnit unit) {
			long nanos = unit.toNanos(amount);
			count.incrementAndGet();
			totalNanos.add(nanos);
			maxNanos.accumulateAndGet(nanos, Math::max);
			window.record(nanos / NANOS_PER_MILLI);
		}

		@Override
		public long count() {
			return count.get();
		}

		@Override
		public double totalTime(TimeUnit unit) {
			return totalNanos.sum() / (double) unit.toNanos(1);
		}

		@Override
		public double max(TimeUnit unit) {
			return maxNanos.get() / (double) unit.toNanos(1);
		}
	}
}
