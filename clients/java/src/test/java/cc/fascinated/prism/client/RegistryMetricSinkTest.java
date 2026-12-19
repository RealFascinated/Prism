package cc.fascinated.prism.client;

import cc.fascinated.prism.client.collector.MetricSink;
import cc.fascinated.prism.client.generated.model.IngestMetric;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RegistryMetricSinkTest {

	@Test
	void countersAndHistogramsReachTheRegistryThroughTheSink() {
		MetricRegistry registry = new MetricRegistry(10, Map.of(), (reason, message, metricName) -> {
		}, 1_000);
		MetricSink sink = new RegistryMetricSink(registry);
		sink.counter("requests", Map.of("route", "/a"), 2);
		sink.counter("requests", Map.of("route", "/a"), 3);
		sink.histogram("latency", Map.of(), 4);
		sink.histogram("latency", Map.of(), 8);

		List<IngestMetric> points = registry.collect(2_000);
		IngestMetric requests = points.stream().filter((point) -> point.getName().equals("requests")).findFirst().orElseThrow();
		IngestMetric latency = points.stream().filter((point) -> point.getName().equals("latency")).findFirst().orElseThrow();
		assertEquals(IngestMetric.KindEnum.COUNTER, requests.getKind());
		assertEquals(5.0, requests.getValue());
		assertEquals(IngestMetric.KindEnum.HISTOGRAM, latency.getKind());
		assertEquals(2L, latency.getHistogram().getCount());
	}
}
