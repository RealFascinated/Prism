package cc.fascinated.prism.client;

import cc.fascinated.prism.client.generated.model.IngestHistogram;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Collects observations into fixed buckets; the buckets of each window are sent. Safe to use from
 * any thread. Get one from {@link PrismClient#histogram(String, java.util.Map)}.
 */
public final class Histogram {

	private final String name;
	private final MetricRegistry.Warnings warnings;
	private long count;
	private double sum;
	private double min = Double.POSITIVE_INFINITY;
	private double max = Double.NEGATIVE_INFINITY;
	private long zero;
	private Map<Integer, Long> buckets = new HashMap<>();

	Histogram(String name, MetricRegistry.Warnings warnings) {
		this.name = name;
		this.warnings = warnings;
	}

	/**
	 * Records one observation. A non-finite value is ignored with a warning to the error listener.
	 *
	 * @param value the observed value
	 */
	public void record(double value) {
		if (!Double.isFinite(value)) {
			warnings.warn(PrismError.Reason.INVALID_METRIC, "histogram '" + name + "' ignores a non-finite value", name);
			return;
		}
		synchronized (this) {
			count++;
			sum += value;
			min = Math.min(min, value);
			max = Math.max(max, value);
			if (value <= 0) {
				zero++;
			} else {
				buckets.merge(HistogramBuckets.index(value), 1L, Long::sum);
			}
		}
	}

	/**
	 * Starts a stopwatch; {@link Timer#stop()} or closing it records the milliseconds since the start.
	 *
	 * @return the running timer
	 */
	public Timer startTimer() {
		return new Timer();
	}

	/**
	 * Runs the work and records how many milliseconds it took, also when it throws.
	 *
	 * @param work the work to time
	 */
	public void time(Runnable work) {
		try (Timer ignored = startTimer()) {
			work.run();
		}
	}

	/**
	 * Runs the work and records how many milliseconds it took, also when it throws.
	 *
	 * @param work the work to time
	 * @param <T> the result type
	 * @return the result of the work
	 */
	public <T> T timeResult(Supplier<T> work) {
		try (Timer ignored = startTimer()) {
			return work.get();
		}
	}

	IngestHistogram take() {
		synchronized (this) {
			if (count == 0) {
				return null;
			}
			Map<Integer, Long> collapsed = HistogramBuckets.collapse(buckets, IngestLimits.MAX_HISTOGRAM_BUCKETS);
			Map<String, Long> wireBuckets = new HashMap<>();
			collapsed.forEach((index, bucketCount) -> wireBuckets.put(String.valueOf(index), bucketCount));
			IngestHistogram data = new IngestHistogram().count(count).sum(sum).min(min).max(max).zero(zero).buckets(wireBuckets);
			count = 0;
			sum = 0;
			min = Double.POSITIVE_INFINITY;
			max = Double.NEGATIVE_INFINITY;
			zero = 0;
			buckets = new HashMap<>();
			return data;
		}
	}

	/** A running stopwatch of a histogram; records once, on {@link #stop()} or {@link #close()}. */
	public final class Timer implements AutoCloseable {

		private final long startedAt = System.nanoTime();
		private boolean stopped;

		private Timer() {
		}

		/**
		 * Records the milliseconds since the timer started. Only the first call records.
		 *
		 * @return the elapsed milliseconds
		 */
		public double stop() {
			double elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000.0;
			if (!stopped) {
				stopped = true;
				record(elapsedMillis);
			}
			return elapsedMillis;
		}

		/** Same as {@link #stop()}, so a timer can be used in try-with-resources. */
		@Override
		public void close() {
			stop();
		}
	}
}
