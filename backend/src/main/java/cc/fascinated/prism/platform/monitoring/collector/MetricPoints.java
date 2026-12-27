package cc.fascinated.prism.platform.monitoring.collector;

import cc.fascinated.prism.analytics.ingest.validation.metric.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.metric.ValidatedHistogram;
import cc.fascinated.prism.analytics.ingest.validation.metric.ValidatedMetric;
import cc.fascinated.prism.common.text.Strings;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The typed metric points of one collection window, built by the collectors. Every point covers the same window, labels
 * are sorted and bounded in length and number, and a value that is not finite is dropped, so what reaches the writer
 * is always storable. A counter point carries the growth in the window, a gauge point the value at its end and a
 * histogram point the observations of the window.
 * <p>
 * Two points of the same series add up (counters) or the later one wins (gauges); a second histogram for one series is
 * a programming error.
 */
final class MetricPoints {

	static final int MAX_LABELS = 16;
	static final int MAX_LABEL_VALUE_LENGTH = 64;
	static final String READ_FAILURES = "monitoring_read_failures";

	private final Instant start;
	private final Instant end;
	private final Map<SeriesKey, ValidatedMetric> points = new LinkedHashMap<>();
	private final List<Runnable> commits = new ArrayList<>();

	/**
	 * @param start start of the window
	 * @param end end of the window, written as the time of every point; after {@code start}
	 */
	MetricPoints(Instant start, Instant end) {
		if (!end.isAfter(start)) {
			throw new IllegalArgumentException("The window must end after it starts");
		}
		this.start = start;
		this.end = end;
	}

	Instant start() {
		return start;
	}

	Instant end() {
		return end;
	}

	/**
	 * Adds a gauge without labels.
	 *
	 * @param name metric name
	 * @param value the value at the end of the window; dropped unless finite
	 */
	void gauge(String name, double value) {
		gauge(name, value, Map.of());
	}

	/**
	 * Adds a gauge.
	 *
	 * @param name metric name
	 * @param value the value at the end of the window; dropped unless finite
	 * @param labels the labels of the series
	 */
	void gauge(String name, double value, Map<String, String> labels) {
		if (!Double.isFinite(value)) {
			return;
		}
		put(new ValidatedMetric(points.size(), name, MetricKind.GAUGE, sorted(labels), start, end, value, null), false);
	}

	/**
	 * Adds a counter increase.
	 *
	 * @param name metric name
	 * @param increase growth in the window; dropped unless finite and above zero
	 * @param labels the labels of the series
	 */
	void counter(String name, double increase, Map<String, String> labels) {
		if (!Double.isFinite(increase) || increase <= 0) {
			return;
		}
		put(new ValidatedMetric(points.size(), name, MetricKind.COUNTER, sorted(labels), start, end, increase, null),
			true);
	}

	/**
	 * Records that a group of figures could not be read in this window, so a missing figure can be told from a zero.
	 *
	 * @param figure the stable name of the group that failed
	 */
	void readFailed(String figure) {
		counter(READ_FAILURES, 1, Map.of("figure", figure));
	}

	/**
	 * Adds a histogram.
	 *
	 * @param name metric name
	 * @param histogram the observations of the window
	 * @param labels the labels of the series
	 * @throws IllegalArgumentException when the series already has a point in this window
	 */
	void histogram(String name, ValidatedHistogram histogram, Map<String, String> labels) {
		put(new ValidatedMetric(points.size(), name, MetricKind.HISTOGRAM, sorted(labels), start, end, histogram.sum(),
			histogram), false);
	}

	/**
	 * Re-adds points taken in an earlier window, stamped with this window. Used for figures that are expensive to
	 * read and published again until they are due.
	 *
	 * @param earlier points of another window
	 */
	void repeat(List<ValidatedMetric> earlier) {
		for (ValidatedMetric point : earlier) {
			put(new ValidatedMetric(points.size(), point.name(), point.kind(), point.labels(), start, end,
				point.value(), point.histogram()), false);
		}
	}

	/**
	 * Registers the action that commits state advanced for this window; it runs once the batch is stored.
	 *
	 * @param commit the action
	 */
	void onCommit(Runnable commit) {
		commits.add(commit);
	}

	/**
	 * Returns the points in the order they were added.
	 */
	List<ValidatedMetric> points() {
		return List.copyOf(points.values());
	}

	/**
	 * Returns the registered commit actions, in registration order.
	 */
	List<Runnable> commits() {
		return List.copyOf(commits);
	}

	/**
	 * Runs the registered commit actions, as the publisher does once the batch is stored.
	 */
	void commit() {
		commits.forEach(Runnable::run);
	}

	private void put(ValidatedMetric point, boolean add) {
		SeriesKey key = new SeriesKey(point.name(), point.labels());
		ValidatedMetric existing = points.get(key);
		if (existing == null) {
			points.put(key, point);
		} else if (point.kind() == MetricKind.HISTOGRAM) {
			throw new IllegalArgumentException("Two histograms for " + point.name() + point.labels());
		} else {
			double value = add ? existing.value() + point.value() : point.value();
			points.put(key, new ValidatedMetric(existing.index(), point.name(), point.kind(), point.labels(), start,
				end, value, null));
		}
	}

	private static SortedMap<String, String> sorted(Map<String, String> labels) {
		if (labels.size() > MAX_LABELS) {
			throw new IllegalArgumentException("A metric carries at most " + MAX_LABELS + " labels");
		}
		TreeMap<String, String> sorted = new TreeMap<>();
		labels.forEach((key, value) -> sorted.put(key, Strings.truncate(value, MAX_LABEL_VALUE_LENGTH)));
		return sorted;
	}

	private record SeriesKey(String name, SortedMap<String, String> labels) {
	}
}
