package cc.fascinated.prism.client;

import cc.fascinated.prism.client.collector.MetricSink;

import java.util.Map;

/**
 * Feeds the measurements of collectors into the client's metric registry. Gauges are one-shot samples; counters and
 * histograms are the registry's latched instruments of the same name and labels.
 */
final class RegistryMetricSink implements MetricSink {

	private final MetricRegistry metrics;

	RegistryMetricSink(MetricRegistry metrics) {
		this.metrics = metrics;
	}

	@Override
	public void gauge(String name, Map<String, String> labels, double value) {
		metrics.sample(name, labels, value, System.currentTimeMillis());
	}

	@Override
	public void counter(String name, Map<String, String> labels, double delta) {
		metrics.counter(name, labels).add(delta);
	}

	@Override
	public void histogram(String name, Map<String, String> labels, double value) {
		metrics.histogram(name, labels).record(value);
	}
}
