package cc.fascinated.prism.platform.monitoring;

import java.util.List;

/**
 * Which meter becomes which event. Series of the meter that agree on the kept tags are merged into one event, so a
 * tag that is not listed here can never add to the number of series.
 *
 * @param meterName Micrometer meter name
 * @param eventName name of the event written for it
 * @param kind how the meter is read
 * @param tags the tags kept as event properties
 */
record MeterSpec(String meterName, String eventName, MeterKind kind, List<String> tags) {

	static MeterSpec gauge(String meterName, String eventName, String... tags) {
		return new MeterSpec(meterName, eventName, MeterKind.GAUGE, List.of(tags));
	}

	static MeterSpec counter(String meterName, String eventName, String... tags) {
		return new MeterSpec(meterName, eventName, MeterKind.COUNTER, List.of(tags));
	}

	static MeterSpec timer(String meterName, String eventName, String... tags) {
		return new MeterSpec(meterName, eventName, MeterKind.TIMER, List.of(tags));
	}
}
