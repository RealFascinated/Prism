package cc.fascinated.prism.platform.monitoring;

import cc.fascinated.prism.analytics.ingest.validation.MetricBuckets;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedHistogram;
import java.util.Map;
import java.util.TreeMap;

/**
 * The observations of one timer in the current window: count, sum, minimum, maximum, the observations at or below zero
 * and the logarithmic buckets of the others. The buckets are bounded by the range of the values, not by their number,
 * and are collapsed again when the window is turned into a point.
 */
final class HistogramWindow {

	private long count;
	private double sum;
	private double min = Double.POSITIVE_INFINITY;
	private double max = Double.NEGATIVE_INFINITY;
	private long zero;
	private final TreeMap<Integer, Long> buckets = new TreeMap<>();

	/**
	 * Adds one observation. A value that is not finite is ignored.
	 *
	 * @param value the observation, in the metric's unit
	 */
	synchronized void record(double value) {
		if (!Double.isFinite(value)) {
			return;
		}
		count++;
		sum += value;
		min = Math.min(min, value);
		max = Math.max(max, value);
		if (value > 0) {
			buckets.merge(MetricBuckets.index(value), 1L, Long::sum);
		} else {
			zero++;
		}
	}

	/**
	 * Takes the observations and starts an empty window.
	 *
	 * @return the observations recorded since the previous call
	 */
	synchronized HistogramWindow drain() {
		HistogramWindow drained = new HistogramWindow();
		drained.count = count;
		drained.sum = sum;
		drained.min = min;
		drained.max = max;
		drained.zero = zero;
		drained.buckets.putAll(buckets);
		count = 0;
		sum = 0;
		min = Double.POSITIVE_INFINITY;
		max = Double.NEGATIVE_INFINITY;
		zero = 0;
		buckets.clear();
		return drained;
	}

	/**
	 * Adds another window's observations to this one. The other window must not be recorded to any more.
	 *
	 * @param other a drained window
	 */
	synchronized void merge(HistogramWindow other) {
		count += other.count;
		sum += other.sum;
		min = Math.min(min, other.min);
		max = Math.max(max, other.max);
		zero += other.zero;
		other.buckets.forEach((index, bucketCount) -> buckets.merge(index, bucketCount, Long::sum));
	}

	synchronized boolean isEmpty() {
		return count == 0;
	}

	/**
	 * Turns the window into the stored form.
	 *
	 * @param maxBuckets most buckets to keep; the lowest are folded together when there are more
	 * @return the histogram; the window must not be empty
	 */
	synchronized ValidatedHistogram toHistogram(int maxBuckets) {
		return new ValidatedHistogram(count, sum, min, max, zero, MetricBuckets.collapse(buckets, maxBuckets));
	}

	synchronized Map<Integer, Long> buckets() {
		return new TreeMap<>(buckets);
	}
}
