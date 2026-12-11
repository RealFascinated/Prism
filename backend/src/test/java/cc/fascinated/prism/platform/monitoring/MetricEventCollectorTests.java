package cc.fascinated.prism.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class MetricEventCollectorTests {

	private static final Instant NOW = Instant.parse("2026-03-04T10:00:00Z");

	private final MeterRegistry registry = new SimpleMeterRegistry();

	private MetricEventCollector collector(MeterSpec... specs) {
		return new MetricEventCollector(registry, List.of(specs));
	}

	private static ValidatedEvent only(List<ValidatedEvent> events) {
		assertThat(events).hasSize(1);
		return events.getFirst();
	}

	@Test
	void gaugesAreReadAsTheyAreAndMergedByTheKeptTags() {
		AtomicInteger heapEden = new AtomicInteger(100);
		AtomicInteger heapOld = new AtomicInteger(50);
		AtomicInteger nonHeap = new AtomicInteger(7);
		registry.gauge("jvm.memory.used", List.of(Tag.of("area", "heap"),
			Tag.of("id", "eden")), heapEden);
		registry.gauge("jvm.memory.used", List.of(Tag.of("area", "heap"),
			Tag.of("id", "old")), heapOld);
		registry.gauge("jvm.memory.used", List.of(Tag.of("area", "nonheap"),
			Tag.of("id", "meta")), nonHeap);

		List<ValidatedEvent> events = collector(MeterSpec.gauge("jvm.memory.used", "jvm_memory_used", "area"))
			.collect(NOW);

		assertThat(events).extracting(ValidatedEvent::eventName).containsOnly("jvm_memory_used");
		assertThat(events).hasSize(2);
		ValidatedEvent heap = events.stream().filter((event) -> "heap".equals(event.properties().get("area")))
			.findFirst().orElseThrow();
		assertThat(heap.value()).isEqualTo(150.0);
		assertThat(heap.properties()).containsOnlyKeys("area");
		assertThat(heap.timestamp()).isEqualTo(NOW);
		assertThat(heapEden.get() + heapOld.get() + nonHeap.get()).as("keeps the gauges reachable").isPositive();
	}

	@Test
	void smallGaugeValuesKeepFullPrecision() {
		registry.gauge("process.cpu.usage", 0.00235);

		assertThat(only(collector(MeterSpec.gauge("process.cpu.usage", "process_cpu_usage")).collect(NOW)).value())
			.isEqualTo(0.00235);
	}

	@Test
	void negativeAndNanGaugesAreSkipped() {
		AtomicInteger unlimited = new AtomicInteger(-1);
		registry.gauge("jvm.memory.max", List.of(Tag.of("area", "nonheap")), unlimited);
		registry.gauge("process.cpu.usage", Double.NaN);

		assertThat(collector(MeterSpec.gauge("jvm.memory.max", "jvm_memory_max", "area"),
			MeterSpec.gauge("process.cpu.usage", "process_cpu_usage")).collect(NOW)).isEmpty();
		assertThat(unlimited.get()).isEqualTo(-1);
	}

	@Test
	void countersReportTheGrowthSinceTheLastCommittedSnapshot() {
		registry.counter("prism.ingest.events").increment(5);
		MetricEventCollector collector = collector(MeterSpec.counter("prism.ingest.events", "ingest_events_accepted"));

		assertThat(only(collector.collect(NOW)).value()).isEqualTo(5.0);
		registry.counter("prism.ingest.events").increment(3);
		assertThat(only(collector.collect(NOW)).value()).as("not committed, so the growth is kept").isEqualTo(8.0);
		collector.commit();

		assertThat(collector.collect(NOW)).as("nothing grew").isEmpty();
		registry.counter("prism.ingest.events").increment(2);
		assertThat(only(collector.collect(NOW)).value()).isEqualTo(2.0);
	}

	@Test
	void timersReportCountMeanAndMaximumOfTheInterval() {
		MetricEventCollector collector = collector(
			MeterSpec.timer("http.server.requests", "http_server_requests", "method", "uri", "status"));
		Timer timer = registry.timer("http.server.requests", "method", "GET", "uri", "/api/v1/orgs/{orgId}", "status",
			"200", "outcome", "SUCCESS");
		timer.record(Duration.ofMillis(10));
		timer.record(Duration.ofMillis(30));

		ValidatedEvent event = only(collector.collect(NOW));
		assertThat(event.eventName()).isEqualTo("http_server_requests");
		assertThat(event.value()).isEqualTo(20.0);
		assertThat(event.properties()).containsEntry("count", 2L).containsEntry("max_ms", 30.0)
			.containsEntry("uri", "/api/v1/orgs/{orgId}").containsEntry("status", "200")
			.containsEntry("method", "GET").doesNotContainKey("outcome");
		collector.commit();

		timer.record(Duration.ofMillis(50));
		ValidatedEvent next = only(collector.collect(NOW));
		assertThat(next.value()).isEqualTo(50.0);
		assertThat(next.properties()).containsEntry("count", 1L);
		collector.commit();
		assertThat(collector.collect(NOW)).isEmpty();
	}

	@Test
	void seriesPerEventAreCapped() {
		for (int index = 0; index < MetricEventCollector.MAX_SERIES_PER_EVENT + 50; index++) {
			registry.counter("prism.ingest.rejected", "code", "code_" + index).increment();
		}

		List<ValidatedEvent> events = collector(MeterSpec.counter("prism.ingest.rejected", "ingest_events_rejected",
			"code")).collect(NOW);

		assertThat(events).hasSize(MetricEventCollector.MAX_SERIES_PER_EVENT);
	}

	@Test
	void longTagValuesAreShortened() {
		registry.counter("prism.auth.logins", "outcome", "x".repeat(500)).increment();

		ValidatedEvent event = only(collector(MeterSpec.counter("prism.auth.logins", "auth_logins", "outcome"))
			.collect(NOW));

		assertThat((String) event.properties().get("outcome")).hasSize(MetricEventCollector.MAX_TAG_VALUE_LENGTH);
	}

	@Test
	void everyShippedSpecUsesOnlyFlatPropertyKeys() {
		for (MeterSpec spec : MeterSpecs.ALL) {
			assertThat(spec.tags()).allSatisfy((tag) -> assertThat(tag).matches("[a-z][a-z0-9_]*"));
			assertThat(spec.eventName()).matches("[a-z][a-z0-9_]*");
		}
	}
}
