package cc.fascinated.prism.platform.monitoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import cc.fascinated.prism.analytics.ingest.validation.MetricBuckets;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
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

class MeterCollectorTests {

	private static final Instant END = Instant.parse("2026-03-04T10:00:00Z");

	private final CompositeMeterRegistry registry = new CompositeMeterRegistry();
	private final HistogramMeterRegistry histograms = new HistogramMeterRegistry(MeterSpecs.TIMER_NAMES);

	MeterCollectorTests() {
		registry.add(new SimpleMeterRegistry());
		registry.add(histograms);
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
	void smallGaugeValuesKeepFullPrecision() {
		registry.gauge("process.cpu.usage", 0.00235);

		assertThat(only(collect(collector(MeterSpec.gauge("process.cpu.usage", "process_cpu_usage")))).value())
			.isEqualTo(0.00235);
	}

	@Test
	void negativeAndNanGaugesAreSkipped() {
		AtomicInteger unlimited = new AtomicInteger(-1);
		registry.gauge("jvm.memory.max", List.of(Tag.of("area", "nonheap")), unlimited);
		registry.gauge("process.cpu.usage", Double.NaN);

		assertThat(collect(collector(MeterSpec.gauge("jvm.memory.max", "jvm_memory_max", "area"),
			MeterSpec.gauge("process.cpu.usage", "process_cpu_usage"))).points()).isEmpty();
	}

	@Test
	void countersReportTheGrowthSinceTheLastCommittedBatchEvenWhileOneIsPending() {
		registry.counter("prism.ingest.events").increment(5);
		MeterCollector collector = collector(MeterSpec.counter("prism.ingest.events", "ingest_events_accepted"));

		MetricPoints first = collect(collector);
		registry.counter("prism.ingest.events").increment(3);
		MetricPoints second = collect(collector);

		assertThat(only(first).kind()).isEqualTo(MetricKind.COUNTER);
		assertThat(only(first).value()).isEqualTo(5.0);
		assertThat(only(second).value()).as("first batch is still pending: no double count").isEqualTo(3.0);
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
		assertThat(point.histogram().zero()).isEqualTo(1);
		assertThat(point.histogram().sum()).isEqualTo(40.0);
		assertThat(point.histogram().min()).isZero();
		assertThat(point.histogram().max()).isEqualTo(30.0);
		assertThat(point.histogram().buckets().keySet()).containsExactly(MetricBuckets.index(10), MetricBuckets.index(30));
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
	void longTagValuesAreShortened() {
		registry.counter("prism.auth.logins", "outcome", "x".repeat(500)).increment();

		ValidatedMetric point = only(collect(collector(MeterSpec.counter("prism.auth.logins", "auth_logins", "outcome"))));

		assertThat(point.labels().get("outcome")).hasSize(MetricPoints.MAX_LABEL_VALUE_LENGTH);
	}

	@Test
	void everyShippedSpecUsesOnlyFlatLabelKeysAndValidMetricNames() {
		for (MeterSpec spec : MeterSpecs.ALL) {
			assertThat(spec.tags()).allSatisfy((tag) -> assertThat(tag).matches("[a-z][a-z0-9_]*"));
			assertThat(spec.metricName()).matches("[a-z][a-z0-9_]*");
		}
	}

	@Test
	void functionCountersAreReadAsGrowth() {
		AtomicInteger started = new AtomicInteger(40);
		FunctionCounter.builder("jvm.threads.started", started, AtomicInteger::doubleValue).register(registry);
		MeterCollector collector = collector(MeterSpec.counter("jvm.threads.started", "jvm_threads_started"));

		MetricPoints first = collect(collector);
		first.commit();
		started.addAndGet(6);

		assertThat(first.points()).as("the lifetime total of the first sample is only the baseline").isEmpty();
		assertThat(only(collect(collector)).value()).isEqualTo(6.0);
	}

	@Test
	void timersWhoseLabelsShortenToTheSameSeriesAreMerged() {
		MeterCollector collector = collector(MeterSpec.timer("http.server.requests", "http_server_requests", "uri"));
		String prefix = "/api/v1/" + "x".repeat(MetricPoints.MAX_LABEL_VALUE_LENGTH);
		registry.timer("http.server.requests", "uri", prefix + "/first").record(Duration.ofMillis(10));
		registry.timer("http.server.requests", "uri", prefix + "/second").record(Duration.ofMillis(30));

		ValidatedMetric point = only(collect(collector));

		assertThat(point.labels().get("uri")).hasSize(MetricPoints.MAX_LABEL_VALUE_LENGTH);
		assertThat(point.histogram().count()).isEqualTo(2);
		assertThat(point.histogram().sum()).isEqualTo(40.0);
	}

	@Test
	void countersWhoseLabelsShortenToTheSameSeriesAreSummed() {
		MeterCollector collector = collector(MeterSpec.counter("prism.auth.logins", "auth_logins", "outcome"));
		registry.counter("prism.auth.logins", "outcome", "x".repeat(80) + "a").increment(2);
		registry.counter("prism.auth.logins", "outcome", "x".repeat(80) + "b").increment(3);

		assertThat(only(collect(collector)).value()).isEqualTo(5.0);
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

	@Test
	void theConnectionPoolAndRuntimeSpecsKeepTheirKindsUnitsAndBoundedLabels() {
		assertThat(MeterSpecs.ALL).filteredOn((spec) -> spec.metricName().startsWith("db_connection")
			|| spec.metricName().startsWith("jvm_") || spec.metricName().startsWith("system_")
			|| spec.metricName().startsWith("process_")).extracting(MeterSpec::metricName, MeterSpec::kind)
			.contains(tuple("jvm_gc_memory_allocated", MeterKind.COUNTER),
				tuple("jvm_gc_memory_promoted", MeterKind.COUNTER), tuple("jvm_threads_started", MeterKind.COUNTER),
				tuple("jvm_threads_peak", MeterKind.GAUGE), tuple("jvm_buffer_memory_used", MeterKind.GAUGE),
				tuple("system_cpu_usage", MeterKind.GAUGE), tuple("system_load_average_1m", MeterKind.GAUGE),
				tuple("process_uptime", MeterKind.GAUGE), tuple("db_connection_timeouts", MeterKind.COUNTER),
				tuple("db_connection_usage", MeterKind.TIMER), tuple("db_connection_creation", MeterKind.TIMER),
				tuple("db_connections_max", MeterKind.GAUGE));
		assertThat(MeterSpecs.TIMER_NAMES).contains("hikaricp.connections.usage", "hikaricp.connections.creation");
	}

	@Test
	void connectionUsageTimersBecomeMillisecondHistograms() {
		registry.timer("hikaricp.connections.usage", "pool", "HikariPool-1").record(Duration.ofMillis(250));

		ValidatedMetric point = only(collect(collector(MeterSpec.timer("hikaricp.connections.usage",
			"db_connection_usage"))));

		assertThat(point.kind()).isEqualTo(MetricKind.HISTOGRAM);
		assertThat(point.labels()).isEmpty();
		assertThat(point.histogram().sum()).isEqualTo(250.0);
	}

	@Test
	void theHistogramRegistryOnlyKeepsTheTimersThatArePublished() {
		registry.timer("some.other.timer").record(Duration.ofMillis(5));

		assertThat(histograms.drain("some.other.timer")).isEmpty();
	}
}
