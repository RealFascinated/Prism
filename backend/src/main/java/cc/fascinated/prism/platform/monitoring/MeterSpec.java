package cc.fascinated.prism.platform.monitoring;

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
 */
record MeterSpec(String meterName, String metricName, MeterKind kind, List<String> tags,
	Map<String, String> requiredTags) {

	static MeterSpec gauge(String meterName, String metricName, String... tags) {
		return new MeterSpec(meterName, metricName, MeterKind.GAUGE, List.of(tags), Map.of());
	}

	static MeterSpec counter(String meterName, String metricName, String... tags) {
		return new MeterSpec(meterName, metricName, MeterKind.COUNTER, List.of(tags), Map.of());
	}

	static MeterSpec timer(String meterName, String metricName, String... tags) {
		return new MeterSpec(meterName, metricName, MeterKind.TIMER, List.of(tags), Map.of());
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
		return new MeterSpec(meterName, metricName, kind, tags, Map.copyOf(required));
	}
}
