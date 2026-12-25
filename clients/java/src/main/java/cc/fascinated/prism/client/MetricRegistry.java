package cc.fascinated.prism.client;

import cc.fascinated.prism.client.generated.model.IngestHistogram;
import cc.fascinated.prism.client.generated.model.IngestMetric;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Holds every metric series of a client and turns them into one {@link IngestMetric} per series and
 * window. A bad metric name or sample is dropped and reported once through {@link Warnings}; bad labels throw,
 * because they decide which series a value belongs to.
 *
 * <p>Latched instruments (counters, gauges, histograms) keep their series for the life of the client. Samples
 * from {@link #sample} are sent once and only count towards the series limits in the window they were taken in.
 */
final class MetricRegistry {

	private static final Pattern NAME_PATTERN = Pattern.compile("[A-Za-z_][A-Za-z0-9_.]*");
	private static final int MAX_REMEMBERED_WARNINGS = 200;
	private static final Map<String, String> OVERFLOW_LABELS = Map.of(IngestLimits.OVERFLOW_LABEL_KEY, "true");

	/** Receives the warnings of the registry. */
	@FunctionalInterface
	interface Warnings {

		/**
		 * @param reason the kind of problem
		 * @param message human readable detail
		 * @param metricName the metric the warning is about
		 */
		void warn(PrismError.Reason reason, String message, String metricName);
	}

	private record Series(Map<String, String> labels, Object instrument) {
	}

	private static final class Family {

		private final IngestMetric.KindEnum kind;
		private final Map<String, Series> series = new ConcurrentHashMap<>();
		/** Label sets sampled in the current window; guarded by this family. */
		private final Set<String> sampledKeys = new HashSet<>();
		private volatile int sampledCount;
		private volatile Series overflow;

		private Family(IngestMetric.KindEnum kind) {
			this.kind = kind;
		}

		private int seriesCount() {
			return series.size() + sampledCount;
		}
	}

	private final Map<String, Family> families = new ConcurrentHashMap<>();
	private final Set<String> warned = ConcurrentHashMap.newKeySet();
	private final Queue<IngestMetric> samples = new ConcurrentLinkedQueue<>();
	private final Map<String, String> defaultLabels;
	private final int maxSeriesPerMetric;
	private final Warnings warnings;
	private volatile long windowStart;

	/**
	 * @param maxSeriesPerMetric label sets kept per metric before new ones overflow
	 * @param defaultLabels labels added to every series; a call cannot change their values
	 * @param warnings receives the problems found
	 * @param nowMillis the start of the first window in epoch milliseconds
	 */
	MetricRegistry(int maxSeriesPerMetric, Map<String, String> defaultLabels, Warnings warnings, long nowMillis) {
		this.maxSeriesPerMetric = maxSeriesPerMetric;
		this.defaultLabels = Map.copyOf(defaultLabels);
		this.warnings = warnings;
		this.windowStart = nowMillis;
	}

	Counter counter(String name, Map<String, String> labels) {
		return (Counter) instrument(IngestMetric.KindEnum.COUNTER, name, labels, Counter::new);
	}

	Gauge gauge(String name, Map<String, String> labels) {
		return (Gauge) instrument(IngestMetric.KindEnum.GAUGE, name, labels, Gauge::new);
	}

	Histogram histogram(String name, Map<String, String> labels) {
		return (Histogram) instrument(IngestMetric.KindEnum.HISTOGRAM, name, labels, Histogram::new);
	}

	/**
	 * Records one gauge measurement that is sent with the next window and never repeated. The window of the sample
	 * runs from the previous window to now, and is never longer than an hour.
	 *
	 * @param name metric name, see {@link PrismClient#counter(String, Map)}
	 * @param labels label set; the default labels are added to it
	 * @param value the measured value; a non-finite value is dropped with a warning
	 * @param nowMillis the time of the measurement in epoch milliseconds
	 * @return true when the sample was accepted, false when it was dropped
	 */
	boolean sample(String name, Map<String, String> labels, double value, long nowMillis) {
		if (!Double.isFinite(value)) {
			warnOnce(PrismError.Reason.INVALID_METRIC, "sample of metric '" + name + "' is not a finite number, dropped", String.valueOf(name));
			return false;
		}
		if (!isValidName(name)) {
			warnOnce(PrismError.Reason.INVALID_METRIC, invalidNameMessage(name), String.valueOf(name));
			return false;
		}
		Map<String, String> checked = checkLabels("metric '" + name + "'", withDefaults(name, labels));
		Family family = families.computeIfAbsent(name, (familyName) -> new Family(IngestMetric.KindEnum.GAUGE));
		if (family.kind != IngestMetric.KindEnum.GAUGE) {
			warnOnce(PrismError.Reason.INVALID_METRIC, "metric '" + name + "' is already a " + family.kind.getValue() + ", not a gauge", name);
			return false;
		}
		String key = seriesKey(checked);
		synchronized (family) {
			if (!family.sampledKeys.contains(key)) {
				if (family.seriesCount() >= maxSeriesPerMetric) {
					warnOnce(PrismError.Reason.METRIC_SERIES_OVERFLOW, "metric '" + name + "' has more than " + maxSeriesPerMetric
						+ " label sets, the sample was dropped", name);
					return false;
				}
				if (projectSeriesCount() >= IngestLimits.MAX_SERIES_PER_PROJECT) {
					warnOnce(PrismError.Reason.METRIC_SERIES_OVERFLOW, "the project has more than " + IngestLimits.MAX_SERIES_PER_PROJECT
						+ " label sets, the sample of metric '" + name + "' was dropped", name);
					return false;
				}
				family.sampledKeys.add(key);
				family.sampledCount = family.sampledKeys.size();
			}
		}
		long end = nowMillis;
		long start = Math.max(windowStart, end - IngestLimits.MAX_METRIC_WINDOW_MILLIS);
		if (start >= end) {
			start = end - 1;
		}
		samples.add(newMetric(name, IngestMetric.KindEnum.GAUGE, checked, start, end, value, null));
		return true;
	}

	/**
	 * Returns the points that have something to report since the previous call, samples included, and resets
	 * counters, histograms and the sample label sets of the window. The window never exceeds one hour.
	 *
	 * @param endMillis the end of the window in epoch milliseconds
	 * @return the points, possibly empty
	 */
	synchronized List<IngestMetric> collect(long endMillis) {
		long start = Math.max(windowStart, endMillis - IngestLimits.MAX_METRIC_WINDOW_MILLIS);
		long end = Math.max(endMillis, start + 1);
		windowStart = end;
		List<IngestMetric> points = new ArrayList<>();
		IngestMetric sample;
		while ((sample = samples.poll()) != null) {
			points.add(sample);
		}
		for (Map.Entry<String, Family> entry : families.entrySet()) {
			Family family = entry.getValue();
			List<Series> all = new ArrayList<>(family.series.values());
			if (family.overflow != null) {
				all.add(family.overflow);
			}
			for (Series series : all) {
				IngestMetric point = switch (family.kind) {
					case COUNTER -> {
						double increase = ((Counter) series.instrument()).take();
						yield increase > 0 ? newMetric(entry.getKey(), family.kind, series.labels(), start, end, increase, null) : null;
					}
					case GAUGE -> {
						Double current = ((Gauge) series.instrument()).current();
						yield current == null ? null : newMetric(entry.getKey(), family.kind, series.labels(), start, end, current, null);
					}
					case HISTOGRAM -> {
						IngestHistogram data = ((Histogram) series.instrument()).take();
						yield data == null ? null : newMetric(entry.getKey(), family.kind, series.labels(), start, end, null, data);
					}
				};
				if (point != null) {
					points.add(point);
				}
			}
			synchronized (family) {
				family.sampledKeys.clear();
				family.sampledCount = 0;
			}
		}
		return points;
	}

	private static IngestMetric newMetric(String name, IngestMetric.KindEnum kind, Map<String, String> labels, long start, long end, Double value, IngestHistogram histogram) {
		return new IngestMetric().name(name).kind(kind).labels(labels).start(start).end(end).value(value).histogram(histogram);
	}

	private Object instrument(IngestMetric.KindEnum kind, String name, Map<String, String> labels, Supplier<Object> create) {
		if (!isValidName(name)) {
			warnOnce(PrismError.Reason.INVALID_METRIC, invalidNameMessage(name), String.valueOf(name));
			return create.get();
		}
		Map<String, String> checked = checkLabels("metric '" + name + "'", withDefaults(name, labels));
		Family family = families.computeIfAbsent(name, (familyName) -> new Family(kind));
		if (family.kind != kind) {
			warnOnce(PrismError.Reason.INVALID_METRIC, "metric '" + name + "' is already a "
				+ family.kind.getValue() + ", not a " + kind.getValue(), name);
			return create.get();
		}
		String key = seriesKey(checked);
		Series existing = family.series.get(key);
		if (existing != null) {
			return existing.instrument();
		}
		synchronized (family) {
			existing = family.series.get(key);
			if (existing != null) {
				return existing.instrument();
			}
			if (family.seriesCount() >= maxSeriesPerMetric) {
				warnOnce(PrismError.Reason.METRIC_SERIES_OVERFLOW, "metric '" + name + "' has more than " + maxSeriesPerMetric
					+ " label sets, new ones are merged into {\"__overflow__\":\"true\"}", name);
				return overflowSeries(family, create).instrument();
			}
			if (projectSeriesCount() >= IngestLimits.MAX_SERIES_PER_PROJECT) {
				warnOnce(PrismError.Reason.METRIC_SERIES_OVERFLOW, "the project has more than " + IngestLimits.MAX_SERIES_PER_PROJECT
					+ " label sets, new ones are merged into {\"__overflow__\":\"true\"}", name);
				return overflowSeries(family, create).instrument();
			}
			Series series = new Series(checked, create.get());
			family.series.put(key, series);
			return series.instrument();
		}
	}

	private static Series overflowSeries(Family family, Supplier<Object> create) {
		if (family.overflow == null) {
			family.overflow = new Series(OVERFLOW_LABELS, create.get());
		}
		return family.overflow;
	}

	private int projectSeriesCount() {
		int total = 0;
		for (Family family : families.values()) {
			total += family.seriesCount();
		}
		return total;
	}

	/**
	 * Adds the default labels to a caller's labels. A caller cannot change a default label, so a different value
	 * for one is refused: the series would otherwise be sent with a label the client does not own.
	 *
	 * @param name the metric the labels belong to
	 * @param labels the caller's labels, or null
	 * @return the merged labels, defaults first
	 * @throws IllegalArgumentException when the caller sets a default label to another value
	 */
	private Map<String, String> withDefaults(String name, Map<String, String> labels) {
		if (labels == null || labels.isEmpty()) {
			return defaultLabels;
		}
		Map<String, String> merged = new LinkedHashMap<>(defaultLabels);
		for (Map.Entry<String, String> label : labels.entrySet()) {
			String labelKey = label.getKey();
			if (labelKey != null && defaultLabels.containsKey(labelKey)) {
				if (!Objects.equals(defaultLabels.get(labelKey), label.getValue())) {
					throw new IllegalArgumentException("label '" + labelKey + "' of metric '" + name
						+ "' is set by the client's default labels and cannot be changed");
				}
				continue;
			}
			merged.put(labelKey, label.getValue());
		}
		return merged;
	}

	/**
	 * Validates the labels of a series. Labels are part of the series identity, so a bad label throws instead of
	 * being dropped.
	 *
	 * @param subject what the labels belong to, named in the message, such as {@code metric 'cpu'} or {@code defaultLabels}
	 * @param labels the merged labels, never null
	 * @return an unmodifiable copy
	 * @throws IllegalArgumentException when a label key or value breaks a limit, the reserved key is used, or the label set is too large
	 */
	static Map<String, String> checkLabels(String subject, Map<String, String> labels) {
		if (labels.size() > IngestLimits.MAX_METRIC_LABELS) {
			throw new IllegalArgumentException(subject + " can have at most " + IngestLimits.MAX_METRIC_LABELS + " labels");
		}
		for (Map.Entry<String, String> label : labels.entrySet()) {
			String labelKey = label.getKey();
			String labelValue = label.getValue();
			if (labelKey == null || labelKey.isEmpty() || labelKey.length() > IngestLimits.MAX_LABEL_KEY_LENGTH) {
				throw new IllegalArgumentException("label key '" + labelKey + "' of " + subject
					+ " must be 1 to " + IngestLimits.MAX_LABEL_KEY_LENGTH + " characters");
			}
			if (IngestLimits.OVERFLOW_LABEL_KEY.equals(labelKey)) {
				throw new IllegalArgumentException("label '" + labelKey + "' of " + subject + " is reserved for the server");
			}
			if (labelValue == null || labelValue.length() > IngestLimits.MAX_LABEL_VALUE_LENGTH) {
				throw new IllegalArgumentException("label '" + labelKey + "' of " + subject
					+ " must be a string of at most " + IngestLimits.MAX_LABEL_VALUE_LENGTH + " characters");
			}
		}
		return Map.copyOf(labels);
	}

	private static boolean isValidName(String name) {
		return name != null && name.length() <= IngestLimits.MAX_NAME_LENGTH && NAME_PATTERN.matcher(name).matches();
	}

	private static String invalidNameMessage(String name) {
		return "invalid metric name '" + name + "': use letters, digits, '_' and '.', not starting with a digit, at most "
			+ IngestLimits.MAX_NAME_LENGTH + " characters";
	}

	private static String seriesKey(Map<String, String> labels) {
		StringBuilder key = new StringBuilder();
		for (Map.Entry<String, String> label : new TreeMap<>(labels).entrySet()) {
			key.append(label.getKey()).append('\u0000').append(label.getValue()).append('\u0001');
		}
		return key.toString();
	}

	private void warnOnce(PrismError.Reason reason, String message, String metricName) {
		if (warned.size() >= MAX_REMEMBERED_WARNINGS || !warned.add(message)) {
			return;
		}
		warnings.warn(reason, message, metricName);
	}
}
