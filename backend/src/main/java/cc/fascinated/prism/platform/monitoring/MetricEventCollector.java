package cc.fascinated.prism.platform.monitoring;

import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.ValueAtPercentile;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Turns the meters of a {@link MeterRegistry} into events: gauges as they are, counters as the growth since the
 * previous snapshot and timers as count, mean and maximum over the same span. The number of series per event name is
 * capped and tag values are shortened, so a misbehaving tag cannot flood the project with distinct property values.
 * <p>
 * A snapshot only becomes the baseline for the next one after {@link #commit()}, so a failed write does not lose the
 * growth it contained.
 */
@Component
public class MetricEventCollector {

	static final int MAX_SERIES_PER_EVENT = 100;
	static final int MAX_TAG_VALUE_LENGTH = 64;

	private static final double P95 = 0.95;

	private final MeterRegistry registry;
	private final List<MeterSpec> specs;
	private Map<Meter.Id, Baseline> baselines = new HashMap<>();
	private Map<Meter.Id, Baseline> staged = new HashMap<>();

	@Autowired
	public MetricEventCollector(MeterRegistry registry) {
		this(registry, MeterSpecs.ALL);
	}

	MetricEventCollector(MeterRegistry registry, List<MeterSpec> specs) {
		this.registry = registry;
		this.specs = specs;
	}

	/**
	 * Reads every meter that has a {@link MeterSpec}.
	 *
	 * @param now the time written on every event
	 * @return the events; empty when nothing changed and no gauge exists
	 */
	public synchronized List<ValidatedEvent> collect(Instant now) {
		staged = new HashMap<>();
		List<ValidatedEvent> events = new ArrayList<>();
		for (MeterSpec spec : specs) {
			Map<List<String>, Series> seriesByTags = new LinkedHashMap<>();
			for (Meter meter : registry.find(spec.meterName()).meters()) {
				List<String> tagValues = tagValues(spec, meter.getId());
				Series series = seriesByTags.get(tagValues);
				if (series == null) {
					if (seriesByTags.size() >= MAX_SERIES_PER_EVENT) {
						continue;
					}
					series = new Series();
					seriesByTags.put(tagValues, series);
				}
				read(spec, meter, series);
			}
			seriesByTags.forEach((tagValues, series) -> toEvent(spec, tagValues, series, now, events));
		}
		return events;
	}

	/**
	 * Makes the last snapshot the baseline of the next one. Call it once the events were stored.
	 */
	public synchronized void commit() {
		baselines = staged;
		staged = new HashMap<>();
	}

	private List<String> tagValues(MeterSpec spec, Meter.Id id) {
		List<String> values = new ArrayList<>(spec.tags().size());
		for (String tag : spec.tags()) {
			String value = id.getTag(tag);
			values.add(value == null ? "" : shorten(value));
		}
		return values;
	}

	private static String shorten(String value) {
		return value.length() <= MAX_TAG_VALUE_LENGTH ? value : value.substring(0, MAX_TAG_VALUE_LENGTH);
	}

	private void read(MeterSpec spec, Meter meter, Series series) {
		switch (spec.kind()) {
			case GAUGE -> {
				if (meter instanceof Gauge gauge && isUsable(gauge.value())) {
					series.value += gauge.value();
					series.seen = true;
				}
			}
			case COUNTER -> {
				double total = meter instanceof Counter counter ? counter.count()
					: meter instanceof FunctionCounter functionCounter ? functionCounter.count() : Double.NaN;
				if (isUsable(total)) {
					Baseline previous = baselines.getOrDefault(meter.getId(), Baseline.ZERO);
					staged.put(meter.getId(), new Baseline(total, 0));
					series.value += Math.max(0, total - previous.total());
					series.seen = true;
				}
			}
			case TIMER -> {
				if (meter instanceof Timer timer) {
					long count = timer.count();
					double totalMillis = timer.totalTime(TimeUnit.MILLISECONDS);
					Baseline previous = baselines.getOrDefault(meter.getId(), Baseline.ZERO);
					staged.put(meter.getId(), new Baseline(totalMillis, count));
					series.count += Math.max(0, count - previous.count());
					series.value += Math.max(0, totalMillis - previous.total());
					series.maxMillis = Math.max(series.maxMillis, timer.max(TimeUnit.MILLISECONDS));
					series.p95Millis = Math.max(series.p95Millis, percentile95(timer));
					series.seen = true;
				}
			}
		}
	}

	private static double percentile95(Timer timer) {
		for (ValueAtPercentile percentile : timer.takeSnapshot().percentileValues()) {
			if (percentile.percentile() == P95) {
				return percentile.value(TimeUnit.MILLISECONDS);
			}
		}
		return 0;
	}

	private void toEvent(MeterSpec spec, List<String> tagValues, Series series, Instant now,
		List<ValidatedEvent> events) {
		if (!series.seen) {
			return;
		}
		Map<String, Object> properties = new LinkedHashMap<>();
		for (int index = 0; index < spec.tags().size(); index++) {
			if (!tagValues.get(index).isEmpty()) {
				properties.put(propertyKey(spec.tags().get(index)), tagValues.get(index));
			}
		}
		switch (spec.kind()) {
			case GAUGE -> events.add(event(spec, now, series.value, properties));
			case COUNTER -> {
				if (series.value > 0) {
					events.add(event(spec, now, series.value, properties));
				}
			}
			case TIMER -> {
				if (series.count > 0) {
					properties.put("count", series.count);
					properties.put("max_ms", round(series.maxMillis));
					if (series.p95Millis > 0) {
						properties.put("p95_ms", round(series.p95Millis));
					}
					events.add(event(spec, now, series.value / series.count, properties));
				}
			}
		}
	}

	private static ValidatedEvent event(MeterSpec spec, Instant now, double value, Map<String, Object> properties) {
		return new ValidatedEvent(spec.eventName(), now, round(value), "", properties);
	}

	private static String propertyKey(String tag) {
		return tag.replace('.', '_');
	}

	private static boolean isUsable(double value) {
		return !Double.isNaN(value) && !Double.isInfinite(value) && value >= 0;
	}

	private static double round(double value) {
		return Math.round(value * 1000.0) / 1000.0;
	}

	private record Baseline(double total, long count) {

		static final Baseline ZERO = new Baseline(0, 0);
	}

	private static final class Series {

		private boolean seen;
		private double value;
		private long count;
		private double maxMillis;
		private double p95Millis;
	}
}
