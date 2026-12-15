package cc.fascinated.prism.platform.monitoring;

import java.util.List;

/**
 * Which meter becomes which metric. Series of the meter that agree on the kept tags are merged into one point, so a
 * tag that is not listed here can never add to the number of series.
 *
 * @param meterName Micrometer meter name
 * @param metricName name of the metric written for it
 * @param kind how the meter is read
 * @param tags the tags kept as labels
 */
record MeterSpec(String meterName, String metricName, MeterKind kind, List<String> tags) {

	static MeterSpec gauge(String meterName, String metricName, String... tags) {
		return new MeterSpec(meterName, metricName, MeterKind.GAUGE, List.of(tags));
	}

	static MeterSpec counter(String meterName, String metricName, String... tags) {
		return new MeterSpec(meterName, metricName, MeterKind.COUNTER, List.of(tags));
	}

	static MeterSpec timer(String meterName, String metricName, String... tags) {
		return new MeterSpec(meterName, metricName, MeterKind.TIMER, List.of(tags));
	}
}
