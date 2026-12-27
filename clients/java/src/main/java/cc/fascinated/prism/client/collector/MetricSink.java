package cc.fascinated.prism.client.collector;

import java.util.Map;

/**
 * Receives the measurements a collector publishes. Each call is one measurement taken at the moment of the call, and
 * the client sends it once. The default labels of the client are added to every call.
 *
 * <p>A {@link #gauge} series that a collector publishes in one round and not in the next reads 0 once, in the round it
 * vanished, so a collector never has to publish zeros for series that went away. Use {@link #reading} for a value
 * where no measurement does not mean 0.
 */
public interface MetricSink {

	/**
	 * Records one gauge measurement.
	 *
	 * @param name the metric name, for example {@code minecraft.heap_used_bytes}
	 * @param labels the label set; may be empty
	 * @param value the measured value; a non-finite value is dropped
	 */
	void gauge(String name, Map<String, String> labels, double value);

	/**
	 * Records one gauge measurement that may be unavailable in some rounds. A round that leaves it out sends nothing
	 * for it, instead of 0.
	 *
	 * @param name the metric name, for example {@code minecraft.tps}
	 * @param labels the label set; may be empty
	 * @param value the measured value; a non-finite value is dropped
	 */
	default void reading(String name, Map<String, String> labels, double value) {
		gauge(name, labels, value);
	}

	/**
	 * Adds an increase to a counter; the client sends the sum of the increases since the last flush.
	 *
	 * @param name the metric name, for example {@code http.requests}
	 * @param labels the label set; may be empty
	 * @param delta the increase, zero or more
	 * @throws IllegalArgumentException when the delta is negative or not a finite number, which fails the round
	 */
	void counter(String name, Map<String, String> labels, double delta);

	/**
	 * Records one observation of a histogram; the client sends the buckets of each window.
	 *
	 * @param name the metric name, for example {@code http.latency_ms}
	 * @param labels the label set; may be empty
	 * @param value the observed value
	 * @throws IllegalArgumentException when the value is not a finite number, which fails the round
	 */
	void histogram(String name, Map<String, String> labels, double value);
}
