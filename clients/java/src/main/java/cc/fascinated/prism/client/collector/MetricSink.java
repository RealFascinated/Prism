package cc.fascinated.prism.client.collector;

import java.util.Map;

/**
 * Receives the gauges a collector publishes. Each call is one measurement taken at the moment of the call; the
 * sink sends it once and never repeats it. The default labels of the client are added to every call.
 */
@FunctionalInterface
public interface MetricSink {

	/**
	 * Records one gauge measurement.
	 *
	 * @param name the metric name, for example {@code minecraft.heap_used_bytes}
	 * @param labels the label set; may be empty
	 * @param value the measured value; a non-finite value is dropped
	 */
	void gauge(String name, Map<String, String> labels, double value);
}
