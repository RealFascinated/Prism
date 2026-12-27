package cc.fascinated.prism.platform.monitoring.collector;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which meter becomes which metric. Series of the meter that agree on the kept tags are merged into one point, so a
 * tag that is not listed here can never add to the number of series.
 *
 * @param meterName Micrometer meter name
 * @param metricName name of the metric written for it
 * @param kind how the meter is read
 * @param tags the tags kept as labels
 * @param requiredTags tag values a meter must carry to be read; other meters of the same name are ignored
 * @param scale factor applied to every counter increment before it is written; 1 leaves it as it is
 */
record MeterSpec(String meterName, String metricName, MeterKind kind, List<String> tags,
	Map<String, String> requiredTags, double scale) {

	static MeterSpec gauge(String meterName, String metricName, String... tags) {
		return new MeterSpec(meterName, metricName, MeterKind.GAUGE, List.of(tags), Map.of(), 1.0);
	}

	static MeterSpec counter(String meterName, String metricName, String... tags) {
		return new MeterSpec(meterName, metricName, MeterKind.COUNTER, List.of(tags), Map.of(), 1.0);
	}

	/**
	 * A counter whose increments are multiplied by {@code scale}, so a rate per second of the published metric reads in
	 * the unit the scale converts to.
	 */
	static MeterSpec scaledCounter(String meterName, String metricName, double scale) {
		return new MeterSpec(meterName, metricName, MeterKind.COUNTER, List.of(), Map.of(), scale);
	}

	static MeterSpec timer(String meterName, String metricName, String... tags) {
		return new MeterSpec(meterName, metricName, MeterKind.TIMER, List.of(tags), Map.of(), 1.0);
	}

	/**
	 * Returns this spec restricted to the meters that carry the given tag value. Used where a meter reports a sentinel
	 * for part of its series, so summing the rest would be misleading.
	 *
	 * @param tag the tag to require
	 * @param value the value it must have
	 */
	MeterSpec onlyWhere(String tag, String value) {
		Map<String, String> required = new HashMap<>(requiredTags);
		required.put(tag, value);
		return new MeterSpec(meterName, metricName, kind, tags, Map.copyOf(required), scale);
	}
}
