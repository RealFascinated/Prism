package cc.fascinated.prism.client;

import cc.fascinated.prism.client.collector.Collector;
import cc.fascinated.prism.client.collector.CollectorOptions;
import cc.fascinated.prism.client.collector.CollectorScheduler;
import cc.fascinated.prism.client.collector.CollectorStatus;
import cc.fascinated.prism.client.collector.HeapCollector;
import cc.fascinated.prism.client.collector.MetricSink;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CollectorSchedulerTest {

	private static final CollectorOptions ONCE = new CollectorOptions(true, Duration.ofHours(1), Duration.ofSeconds(5), 10);

	private record Gauge(String name, double value) {
	}

	private final List<Gauge> gauges = new CopyOnWriteArrayList<>();
	private CollectorScheduler scheduler;

	@BeforeEach
	void createScheduler() {
		scheduler = new CollectorScheduler((name, labels, value) -> gauges.add(new Gauge(name, value)));
	}

	@AfterEach
	void closeScheduler() {
		scheduler.close();
	}

	private static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		while (!condition.getAsBoolean()) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("condition not met in time");
			}
			Thread.sleep(5);
		}
	}

	private CollectorStatus status(String name) {
		return scheduler.statuses().stream().filter((status) -> status.name().equals(name)).findFirst().orElseThrow();
	}

	/** A collector whose snapshot is a constant value and whose gauge is that value. */
	private static Collector<Double> constant(double value) {
		return new Collector<>() {
			@Override
			public CompletionStage<Double> collect() {
				return CompletableFuture.completedFuture(value);
			}

			@Override
			public void publish(Double snapshot, MetricSink sink) {
				sink.gauge("constant", Map.of(), snapshot);
			}
		};
	}

	@Test
	void aSuccessfulRoundPublishesOnceAndRecordsIt() throws Exception {
		scheduler.register("constant", constant(4.0), ONCE);
		awaitTrue(() -> status("constant").lastSuccessAt() != null);
		assertEquals(List.of(new Gauge("constant", 4.0)), gauges);
		assertTrue(status("constant").enabled());
		assertNull(status("constant").lastFailure());
	}

	@Test
	void aHeapCollectorPublishesTheUsedHeap() throws Exception {
		scheduler.register("heap", new HeapCollector("jvm.heap_used_bytes"), ONCE);
		awaitTrue(() -> !gauges.isEmpty());
		assertEquals("jvm.heap_used_bytes", gauges.get(0).name());
		assertTrue(gauges.get(0).value() > 0);
	}

	@Test
	void aRoundStillInFlightSkipsItsOverlappingTicks() throws Exception {
		AtomicInteger collections = new AtomicInteger();
		CompletableFuture<Double> neverReady = new CompletableFuture<>();
		scheduler.register("slow", new Collector<Double>() {
			@Override
			public CompletionStage<Double> collect() {
				collections.incrementAndGet();
				return neverReady;
			}

			@Override
			public void publish(Double snapshot, MetricSink sink) {
				sink.gauge("slow", Map.of(), snapshot);
			}
		}, new CollectorOptions(true, Duration.ofMillis(5), Duration.ofHours(1), 10));
		Thread.sleep(200);
		assertEquals(1, collections.get());
		neverReady.complete(1.0);
	}

	@Test
	void aLateSnapshotAfterItsTimeoutIsDiscarded() throws Exception {
		CompletableFuture<Double> late = new CompletableFuture<>();
		scheduler.register("late", new Collector<Double>() {
			@Override
			public CompletionStage<Double> collect() {
				return late;
			}

			@Override
			public void publish(Double snapshot, MetricSink sink) {
				sink.gauge("late", Map.of(), snapshot);
			}
		}, new CollectorOptions(true, Duration.ofHours(1), Duration.ofMillis(20), 10));
		awaitTrue(() -> status("late").lastFailure() != null);
		assertTrue(status("late").lastFailure().contains("did not finish within 20 ms"));
		late.complete(9.0);
		Thread.sleep(50);
		assertTrue(gauges.isEmpty());
		assertNull(status("late").lastSuccessAt());
	}

	@Test
	void aThrowingCollectorDoesNotStopTheOthers() throws Exception {
		scheduler.register("broken", new Collector<Double>() {
			@Override
			public CompletionStage<Double> collect() {
				throw new IllegalStateException("boom");
			}

			@Override
			public void publish(Double snapshot, MetricSink sink) {
			}
		}, ONCE);
		scheduler.register("constant", constant(2.0), ONCE);
		awaitTrue(() -> status("broken").lastFailure() != null && status("constant").lastSuccessAt() != null);
		assertEquals("IllegalStateException: boom", status("broken").lastFailure());
		assertEquals(List.of(new Gauge("constant", 2.0)), gauges);
	}

	@Test
	void gaugesBeyondTheSeriesCapAreDroppedAndReported() throws Exception {
		scheduler.register("wide", new Collector<Integer>() {
			@Override
			public CompletionStage<Integer> collect() {
				return CompletableFuture.completedFuture(3);
			}

			@Override
			public void publish(Integer snapshot, MetricSink sink) {
				for (int index = 0; index < snapshot; index++) {
					sink.gauge("wide." + index, Map.of(), index);
				}
			}
		}, new CollectorOptions(true, Duration.ofHours(1), Duration.ofSeconds(5), 2));
		awaitTrue(() -> status("wide").lastFailure() != null);
		assertEquals(2, gauges.size());
		assertTrue(status("wide").lastFailure().contains("dropped 1"));
	}

	@Test
	void aDisabledCollectorNeverRuns() throws Exception {
		AtomicInteger collections = new AtomicInteger();
		scheduler.register("off", new Collector<Double>() {
			@Override
			public CompletionStage<Double> collect() {
				collections.incrementAndGet();
				return CompletableFuture.completedFuture(1.0);
			}

			@Override
			public void publish(Double snapshot, MetricSink sink) {
			}
		}, new CollectorOptions(false, Duration.ofMillis(5), Duration.ofSeconds(5), 10));
		Thread.sleep(50);
		assertEquals(0, collections.get());
		assertFalse(status("off").enabled());
	}

	@Test
	void aDuplicateNameIsRefused() {
		scheduler.register("name", constant(1.0), CollectorOptions.defaults());
		assertThrows(IllegalArgumentException.class, () -> scheduler.register("name", constant(2.0), CollectorOptions.defaults()));
	}

	@Test
	void optionsOutsideTheirLimitsAreRefused() {
		assertThrows(IllegalArgumentException.class, () -> new CollectorOptions(true, Duration.ZERO, Duration.ofSeconds(1), 1));
		assertThrows(IllegalArgumentException.class, () -> new CollectorOptions(true, Duration.ofSeconds(1), Duration.ofHours(2), 1));
		assertThrows(IllegalArgumentException.class, () -> new CollectorOptions(true, Duration.ofSeconds(1), Duration.ofSeconds(1), 0));
	}

	@Test
	void closeCancelsARoundStillRunningAndRefusesNewCollectors() throws Exception {
		CompletableFuture<Double> neverReady = new CompletableFuture<>();
		scheduler.register("pending", new Collector<Double>() {
			@Override
			public CompletionStage<Double> collect() {
				return neverReady;
			}

			@Override
			public void publish(Double snapshot, MetricSink sink) {
				sink.gauge("pending", Map.of(), snapshot);
			}
		}, ONCE);
		Thread.sleep(20);
		scheduler.close();
		assertThrows(IllegalStateException.class, () -> scheduler.register("after", constant(1.0), ONCE));
		neverReady.complete(5.0);
		Thread.sleep(50);
		assertTrue(gauges.isEmpty());
	}
}
