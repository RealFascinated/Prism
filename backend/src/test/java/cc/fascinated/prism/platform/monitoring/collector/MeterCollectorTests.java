package cc.fascinated.prism.platform.monitoring.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import cc.fascinated.prism.analytics.ingest.validation.metric.MetricBuckets;
import cc.fascinated.prism.analytics.ingest.validation.metric.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.metric.ValidatedMetric;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.composite.CompositeMeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class MeterCollectorTests {

	private static final Instant END = Instant.parse("2026-03-04T10:00:00Z");

	private final CompositeMeterRegistry registry = new CompositeMeterRegistry();
	private final HistogramMeterRegistry histograms = new HistogramMeterRegistry(MeterSpecs.TIMER_NAMES);

	MeterCollectorTests() {
		registry.add(new SimpleMeterRegistry());
		registry.add(histograms);
	}

	/**
	 * The two series shapes that can collapse into one after their labels are shortened.
	 */
	private enum SeriesKind {
		COUNTER,
		TIMER
	}

	private MeterCollector collector(MeterSpec... specs) {
		return new MeterCollector(registry, histograms, List.of(specs), 512);
	}

	private static MetricPoints window() {
		return new MetricPoints(END.minusSeconds(30), END);
	}

	private static ValidatedMetric only(MetricPoints points) {
		assertThat(points.points()).hasSize(1);
		return points.points().getFirst();
	}

	private static MetricPoints collect(MeterCollector collector) {
		MetricPoints points = window();
		collector.collect(points);
		return points;
	}

	@Test
	void gaugesAreReadAsTheyAreAndMergedByTheKeptTags() {
		AtomicInteger heapEden = new AtomicInteger(100);
		AtomicInteger heapOld = new AtomicInteger(50);
		AtomicInteger nonHeap = new AtomicInteger(7);
		registry.gauge("jvm.memory.used", List.of(Tag.of("area", "heap"), Tag.of("id", "eden")), heapEden);
		registry.gauge("jvm.memory.used", List.of(Tag.of("area", "heap"), Tag.of("id", "old")), heapOld);
		registry.gauge("jvm.memory.used", List.of(Tag.of("area", "nonheap"), Tag.of("id", "meta")), nonHeap);

		List<ValidatedMetric> points = collect(collector(MeterSpec.gauge("jvm.memory.used", "jvm_memory_used", "area")))
			.points();

		assertThat(points).extracting(ValidatedMetric::name).containsOnly("jvm_memory_used");
		assertThat(points).extracting(ValidatedMetric::kind).containsOnly(MetricKind.GAUGE);
		ValidatedMetric heap = points.stream().filter((point) -> "heap".equals(point.labels().get("area"))).findFirst()
			.orElseThrow();
		assertThat(heap.value()).isEqualTo(150.0);
		assertThat(heap.labels()).containsOnlyKeys("area");
		assertThat(points).hasSize(2);
	}

	@Test
	void countersReportTheGrowthSinceTheLastCommittedBatchEvenWhileOneIsPending() {
		registry.counter("prism.ingest.events").increment(5);
		AtomicInteger started = new AtomicInteger(40);
		FunctionCounter.builder("jvm.threads.started", started, AtomicInteger::doubleValue).register(registry);
		MeterCollector collector = collector(MeterSpec.counter("prism.ingest.events", "ingest_events_accepted"),
			MeterSpec.counter("jvm.threads.started", "jvm_threads_started"));

		MetricPoints first = collect(collector);
		registry.counter("prism.ingest.events").increment(3);
		started.addAndGet(6);
		MetricPoints second = collect(collector);

		assertThat(only(first).kind()).isEqualTo(MetricKind.COUNTER);
		assertThat(only(first).value()).as("a function counter's first sample is only its baseline").isEqualTo(5.0);
		assertThat(second.points()).extracting(ValidatedMetric::name, ValidatedMetric::value)
			.containsExactlyInAnyOrder(tuple("ingest_events_accepted", 3.0), tuple("jvm_threads_started", 6.0));
		first.commit();
		second.commit();
		assertThat(collect(collector).points()).as("nothing grew").isEmpty();
	}

	@Test
	void aRollbackReturnsTheBaselinesToTheLastCommittedBatch() {
		registry.counter("prism.ingest.events").increment(5);
		MeterCollector collector = collector(MeterSpec.counter("prism.ingest.events", "ingest_events_accepted"));
		collect(collector).commit();
		registry.counter("prism.ingest.events").increment(2);
		collect(collector);
		registry.counter("prism.ingest.events").increment(4);
		collect(collector);

		collector.rollback();

		assertThat(only(collect(collector)).value()).isEqualTo(6.0);
	}

	@Test
	void timersBecomeHistogramsOfTheirObservationsInMilliseconds() {
		MeterCollector collector = collector(
			MeterSpec.timer("http.server.requests", "http_server_requests", "method", "uri", "status"));
		Timer ok = registry.timer("http.server.requests", "method", "GET", "uri", "/api/v1/orgs/{orgId}", "status", "200",
			"outcome", "SUCCESS");
		Timer ok2 = registry.timer("http.server.requests", "method", "GET", "uri", "/api/v1/orgs/{orgId}", "status", "200",
			"outcome", "SUCCESS", "exception", "none");
		ok.record(Duration.ofMillis(10));
		ok2.record(Duration.ofMillis(30));
		ok.record(Duration.ZERO);

		ValidatedMetric point = only(collect(collector));

		assertThat(point.kind()).isEqualTo(MetricKind.HISTOGRAM);
		assertThat(point.name()).isEqualTo("http_server_requests");
		assertThat(point.labels()).containsOnlyKeys("method", "uri", "status").containsEntry("status", "200");
		assertThat(point.histogram().count()).isEqualTo(3);
		assertThat(point.histogram().sum()).isEqualTo(40.0);
		assertThat(collect(collector).points()).as("the window was taken").isEmpty();
		ok.record(Duration.ofMillis(50));
		assertThat(only(collect(collector)).histogram().count()).isEqualTo(1);
	}

	@Test
	void theBucketsOfAWindowAreCollapsedToTheLimit() {
		MeterCollector collector = new MeterCollector(registry, histograms,
			List.of(MeterSpec.timer("jvm.gc.pause", "jvm_gc_pause", "action")), 3);
		Timer timer = registry.timer("jvm.gc.pause", "action", "end of minor GC");
		for (int millis = 1; millis <= 100; millis++) {
			timer.record(Duration.ofMillis(millis));
		}

		ValidatedMetric point = only(collect(collector));

		assertThat(point.histogram().buckets()).hasSize(3);
		assertThat(point.histogram().buckets().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(100);
		assertThat(point.histogram().buckets().lastKey()).isEqualTo(MetricBuckets.index(100));
	}

	@Test
	void seriesPerMetricAreCapped() {
		for (int index = 0; index < MeterCollector.MAX_SERIES_PER_METRIC + 50; index++) {
			registry.counter("prism.ingest.rejected", "code", "code_" + index).increment();
			registry.timer("jvm.gc.pause", "action", "action_" + index).record(Duration.ofMillis(1));
		}

		MetricPoints counters = collect(collector(MeterSpec.counter("prism.ingest.rejected", "ingest_events_rejected",
			"code")));
		MetricPoints timers = collect(collector(MeterSpec.timer("jvm.gc.pause", "jvm_gc_pause", "action")));

		assertThat(counters.points()).hasSize(MeterCollector.MAX_SERIES_PER_METRIC);
		assertThat(timers.points()).hasSize(MeterCollector.MAX_SERIES_PER_METRIC);
	}

	@Test
	void everyShippedSpecUsesOnlyFlatLabelKeysAndValidMetricNames() {
		for (MeterSpec spec : MeterSpecs.ALL) {
			assertThat(spec.tags()).allSatisfy((tag) -> assertThat(tag).matches("[a-z][a-z0-9_]*"));
			assertThat(spec.metricName()).matches("[a-z][a-z0-9_]*");
		}
	}

	@ParameterizedTest
	@EnumSource(SeriesKind.class)
	void labelsThatShortenToTheSameSeriesAreMerged(SeriesKind kind) {
		String prefix = "x".repeat(MetricPoints.MAX_LABEL_VALUE_LENGTH);
		String firstLabel = prefix + "a";
		String secondLabel = prefix + "b";

		switch (kind) {
			case COUNTER -> {
				MeterCollector collector = collector(MeterSpec.counter("prism.auth.logins", "auth_logins", "outcome"));
				registry.counter("prism.auth.logins", "outcome", firstLabel).increment(2);
				registry.counter("prism.auth.logins", "outcome", secondLabel).increment(3);

				assertThat(only(collect(collector)).value()).isEqualTo(5.0);
			}
			case TIMER -> {
				MeterCollector collector = collector(MeterSpec.timer("http.server.requests", "http_server_requests", "uri"));
				registry.timer("http.server.requests", "uri", firstLabel).record(Duration.ofMillis(10));
				registry.timer("http.server.requests", "uri", secondLabel).record(Duration.ofMillis(30));

				ValidatedMetric point = only(collect(collector));

				assertThat(point.histogram().count()).isEqualTo(2);
				assertThat(point.histogram().sum()).isEqualTo(40.0);
			}
		}
	}

	@Test
	void memoryMaxIsPublishedForTheHeapOnlyAndNeverForAreasWithAnUnboundedPool() {
		registry.gauge("jvm.memory.max", List.of(Tag.of("area", "heap"), Tag.of("id", "eden")), new AtomicInteger(-1));
		registry.gauge("jvm.memory.max", List.of(Tag.of("area", "heap"), Tag.of("id", "old")), new AtomicInteger(1000));
		registry.gauge("jvm.memory.max", List.of(Tag.of("area", "nonheap"), Tag.of("id", "meta")),
			new AtomicInteger(-1));
		registry.gauge("jvm.memory.max", List.of(Tag.of("area", "nonheap"), Tag.of("id", "code")),
			new AtomicInteger(240));

		ValidatedMetric point = only(collect(collector(
			MeterSpecs.ALL.stream().filter((spec) -> spec.metricName().equals("jvm_memory_max")).findFirst()
				.orElseThrow())));

		assertThat(point.labels()).containsEntry("area", "heap");
		assertThat(point.value()).isEqualTo(1000.0);
	}
}
