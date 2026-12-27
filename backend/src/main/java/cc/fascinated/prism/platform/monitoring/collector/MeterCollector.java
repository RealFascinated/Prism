package cc.fascinated.prism.platform.monitoring.collector;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import cc.fascinated.prism.common.text.Strings;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Turns the meters of Prism's registry into metric points: gauges as they are, counters as the growth since the
 * previous collection and timers as the histogram of their observations in the window. The number of series per
 * metric is capped and label values are shortened, so a misbehaving tag cannot flood the project.
 * <p>
 * Label values are shortened before series are told apart, so meters whose values only differ past the limit merge
 * into one series (counters and gauges add up, timers merge their observations). A {@link FunctionCounter} reports a
 * total that started before Prism did, so its first sample only sets the baseline.
 * <p>
 * Counter baselines only become final once the batch that carried the growth was stored, see {@link StagedValue}.
 * Timer observations are taken out of {@link HistogramMeterRegistry} into the batch when it is collected, so they
 * keep flowing while an earlier batch is still being retried.
 */
@Component
public class MeterCollector implements PointCollector {

	static final int MAX_SERIES_PER_METRIC = 100;

	private final MeterRegistry registry;
	private final HistogramMeterRegistry histograms;
	private final List<MeterSpec> specs;
	private final int maxHistogramBuckets;
	private final StagedValue<Map<Meter.Id, Double>> baselines = new StagedValue<>(Map.of());

	@Autowired
	public MeterCollector(MeterRegistry registry, HistogramMeterRegistry histograms, IngestProperties properties) {
		this(registry, histograms, MeterSpecs.ALL, properties.maxHistogramBuckets());
	}

	MeterCollector(MeterRegistry registry, HistogramMeterRegistry histograms, List<MeterSpec> specs,
		int maxHistogramBuckets) {
		this.registry = registry;
		this.histograms = histograms;
		this.specs = specs;
		this.maxHistogramBuckets = maxHistogramBuckets;
	}

	@Override
	public synchronized void collect(MetricPoints points) {
		Map<Meter.Id, Double> previous = baselines.staged();
		Map<Meter.Id, Double> current = new HashMap<>();
		for (MeterSpec spec : specs) {
			switch (spec.kind()) {
				case GAUGE -> collectGauges(spec, points);
				case COUNTER -> collectCounters(spec, points, previous, current);
				case TIMER -> collectTimers(spec, points);
			}
		}
		baselines.stage(current, points::onCommit);
	}

	@Override
	public synchronized void rollback() {
		baselines.rollback();
	}

	private void collectGauges(MeterSpec spec, MetricPoints points) {
		Map<List<String>, Double> sums = new LinkedHashMap<>();
		for (Meter meter : meters(spec)) {
			if (meter instanceof Gauge gauge && isUsable(gauge.value())) {
				add(sums, tagValues(spec, meter.getId()), gauge.value());
			}
		}
		sums.forEach((tagValues, value) -> points.gauge(spec.metricName(), value, labels(spec, tagValues)));
	}

	private void collectCounters(MeterSpec spec, MetricPoints points, Map<Meter.Id, Double> previous,
		Map<Meter.Id, Double> current) {
		Map<List<String>, Double> growth = new LinkedHashMap<>();
		for (Meter meter : meters(spec)) {
			double total = meter instanceof Counter counter ? counter.count()
				: meter instanceof FunctionCounter functionCounter ? functionCounter.count() : Double.NaN;
			if (isUsable(total)) {
				current.put(meter.getId(), total);
				if (meter instanceof FunctionCounter && !previous.containsKey(meter.getId())) {
					continue;
				}
				add(growth, tagValues(spec, meter.getId()), Math.max(0, total - previous.getOrDefault(meter.getId(), 0.0)) * spec.scale());
			}
		}
		growth.forEach((tagValues, value) -> points.counter(spec.metricName(), value, labels(spec, tagValues)));
	}

	private void collectTimers(MeterSpec spec, MetricPoints points) {
		Map<List<String>, HistogramWindow> windows = new LinkedHashMap<>();
		histograms.drain(spec.meterName()).forEach((id, window) -> {
			List<String> tagValues = tagValues(spec, id);
			HistogramWindow merged = windows.get(tagValues);
			if (merged == null && windows.size() < MAX_SERIES_PER_METRIC) {
				merged = new HistogramWindow();
				windows.put(tagValues, merged);
			}
			if (merged != null) {
				merged.merge(window);
			}
		});
		windows.forEach((tagValues, window) -> points.histogram(spec.metricName(),
			window.toHistogram(maxHistogramBuckets), labels(spec, tagValues)));
	}

	private static void add(Map<List<String>, Double> series, List<String> tagValues, double value) {
		if (series.size() >= MAX_SERIES_PER_METRIC && !series.containsKey(tagValues)) {
			return;
		}
		series.merge(tagValues, value, Double::sum);
	}

	private List<Meter> meters(MeterSpec spec) {
		return registry.find(spec.meterName()).meters().stream()
			.filter((meter) -> spec.requiredTags().entrySet().stream()
				.allMatch((required) -> required.getValue().equals(meter.getId().getTag(required.getKey()))))
			.toList();
	}

	private static List<String> tagValues(MeterSpec spec, Meter.Id id) {
		return spec.tags().stream()
			.map((tag) -> id.getTag(tag) == null ? "" : Strings.truncate(id.getTag(tag), MetricPoints.MAX_LABEL_VALUE_LENGTH))
			.toList();
	}

	private static Map<String, String> labels(MeterSpec spec, List<String> tagValues) {
		Map<String, String> labels = new LinkedHashMap<>();
		for (int index = 0; index < spec.tags().size(); index++) {
			if (!tagValues.get(index).isEmpty()) {
				labels.put(spec.tags().get(index).replace('.', '_'), tagValues.get(index));
			}
		}
		return labels;
	}

	/**
	 * Whether a meter value can be published: a real, non-negative number.
	 *
	 * @param value the value read from a meter
	 */
	static boolean isUsable(double value) {
		return Double.isFinite(value) && value >= 0;
	}
}
