package cc.fascinated.prism.client;

import cc.fascinated.prism.client.generated.model.IngestHistogram;
import cc.fascinated.prism.client.generated.model.IngestMetric;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Holds every metric series of a client and turns them into one {@link IngestMetric} per series and
 * window. Invalid input never throws: it is dropped and reported once through {@link Warnings}.
 */
final class MetricRegistry {

	private static final Pattern NAME_PATTERN = Pattern.compile("[A-Za-z_][A-Za-z0-9_.]*");
	private static final int MAX_REMEMBERED_WARNINGS = 200;
	private static final Map<String, String> OVERFLOW_LABELS = Map.of("__overflow__", "true");

	/** Receives the warnings of the registry. */
	@FunctionalInterface
	interface Warnings {

		/**
		 * @param reason what kind of warning it is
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
		private volatile Series overflow;

		private Family(IngestMetric.KindEnum kind) {
			this.kind = kind;
		}
	}

	private final Map<String, Family> families = new ConcurrentHashMap<>();
	private final Set<String> warned = ConcurrentHashMap.newKeySet();
	private final int maxSeriesPerMetric;
	private final Warnings warnings;
	private long windowStart;

	MetricRegistry(int maxSeriesPerMetric, Warnings warnings, long nowMillis) {
		this.maxSeriesPerMetric = maxSeriesPerMetric;
		this.warnings = warnings;
		this.windowStart = nowMillis;
	}

	Counter counter(String name, Map<String, String> labels) {
		return (Counter) instrument(IngestMetric.KindEnum.COUNTER, name, labels, (metricName) -> new Counter(metricName, this::warnOnce));
	}

	Gauge gauge(String name, Map<String, String> labels) {
		return (Gauge) instrument(IngestMetric.KindEnum.GAUGE, name, labels, (metricName) -> new Gauge(metricName, this::warnOnce));
	}

	Histogram histogram(String name, Map<String, String> labels) {
		return (Histogram) instrument(IngestMetric.KindEnum.HISTOGRAM, name, labels, (metricName) -> new Histogram(metricName, this::warnOnce));
	}

	/**
	 * Returns one point per series that has something to report since the previous call and resets
	 * counters and histograms. The window never exceeds one hour.
	 *
	 * @param endMillis the end of the window in epoch milliseconds
	 * @return the points, possibly empty
	 */
	synchronized List<IngestMetric> collect(long endMillis) {
		long start = Math.max(windowStart, endMillis - IngestLimits.MAX_METRIC_WINDOW_MILLIS);
		long end = Math.max(endMillis, start + 1);
		windowStart = end;
		List<IngestMetric> points = new ArrayList<>();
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
		}
		return points;
	}

	private static IngestMetric newMetric(String name, IngestMetric.KindEnum kind, Map<String, String> labels, long start, long end, Double value, IngestHistogram histogram) {
		return new IngestMetric().name(name).kind(kind).labels(labels).start(start).end(end).value(value).histogram(histogram);
	}

	private Object instrument(IngestMetric.KindEnum kind, String name, Map<String, String> labels, java.util.function.Function<String, Object> create) {
		if (name == null || name.length() > IngestLimits.MAX_NAME_LENGTH || !NAME_PATTERN.matcher(name).matches()) {
			warnOnce(PrismError.Reason.INVALID_METRIC, "invalid metric name '" + name
				+ "': use letters, digits, '_' and '.', not starting with a digit, at most " + IngestLimits.MAX_NAME_LENGTH + " characters", String.valueOf(name));
			return create.apply(String.valueOf(name));
		}
		Family family = families.computeIfAbsent(name, (key) -> new Family(kind));
		if (family.kind != kind) {
			warnOnce(PrismError.Reason.INVALID_METRIC, "metric '" + name + "' is already a "
				+ family.kind.getValue() + ", not a " + kind.getValue(), name);
			return create.apply(name);
		}
		Map<String, String> checked = checkLabels(name, labels);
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
			if (family.series.size() >= maxSeriesPerMetric) {
				warnOnce(PrismError.Reason.METRIC_SERIES_OVERFLOW, "metric '" + name + "' has more than " + maxSeriesPerMetric
					+ " label sets, new ones are merged into {\"__overflow__\":\"true\"}", name);
				if (family.overflow == null) {
					family.overflow = new Series(OVERFLOW_LABELS, create.apply(name));
				}
				return family.overflow.instrument();
			}
			Series series = new Series(checked, create.apply(name));
			family.series.put(key, series);
			return series.instrument();
		}
	}

	private Map<String, String> checkLabels(String name, Map<String, String> labels) {
		Map<String, String> kept = new LinkedHashMap<>();
		if (labels == null) {
			return kept;
		}
		for (Map.Entry<String, String> label : labels.entrySet()) {
			String labelKey = label.getKey();
			String labelValue = label.getValue();
			if (labelKey == null || labelKey.isEmpty() || labelKey.length() > IngestLimits.MAX_LABEL_KEY_LENGTH) {
				warnOnce(PrismError.Reason.INVALID_METRIC, "label key '" + labelKey + "' of metric '" + name
					+ "' is empty or longer than " + IngestLimits.MAX_LABEL_KEY_LENGTH + " characters, dropped", name);
				continue;
			}
			if (labelValue == null || labelValue.length() > IngestLimits.MAX_LABEL_VALUE_LENGTH) {
				warnOnce(PrismError.Reason.INVALID_METRIC, "label '" + labelKey + "' of metric '" + name
					+ "' must be a string of at most " + IngestLimits.MAX_LABEL_VALUE_LENGTH + " characters, dropped", name);
				continue;
			}
			if (kept.size() >= IngestLimits.MAX_METRIC_LABELS) {
				warnOnce(PrismError.Reason.INVALID_METRIC, "metric '" + name + "' has more than "
					+ IngestLimits.MAX_METRIC_LABELS + " labels, the extra ones are dropped", name);
				break;
			}
			kept.put(labelKey, labelValue);
		}
		return Map.copyOf(kept);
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
