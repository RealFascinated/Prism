package cc.fascinated.prism.minecraft.paper.collector;

import cc.fascinated.prism.client.collector.Collector;
import cc.fascinated.prism.client.collector.CollectorOptions;
import cc.fascinated.prism.client.collector.CollectorScheduler;
import cc.fascinated.prism.client.collector.MetricSink;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class CollectorTest {

	@Test
	void testChunkChurnNeverGoesNegative() {
		WorldTally tally = new WorldTally();
		tally.worldLoaded("world", Path.of("world"));
		tally.chunkLoaded("world");
		tally.chunkLoaded("world");
		for (int index = 0; index < 5; index++) {
			tally.chunkUnloaded("world");
		}
		tally.chunkUnloaded("unknown");
		tally.entityRemoved("unknown", null);

		WorldTally.Snapshot snapshot = tally.snapshot();
		Assertions.assertEquals(0, snapshot.loadedChunks());
		Assertions.assertEquals(0, snapshot.worlds().get("world").chunks());
	}

	@Test
	void testMobTypesAreChosenInAFixedOrderAndTheRestSumAsOther() {
		Map<String, Long> counts = Map.of("zombie", 5L, "cow", 2L, "skeleton", 1L, "bat", 3L, "creeper", 4L);

		Map<String, Long> summary = MobCollector.summarize(counts, 3);

		Assertions.assertEquals(Map.of("zombie", 5L, "skeleton", 1L, "creeper", 4L, "other", 5L), summary);
	}

	@Test
	void testTickReadingSkipsMissingValues() {
		TickReader pending = () -> new CompletableFuture<>();
		TickCollector collector = new TickCollector(pending);
		collector.collect();

		RecordingSink sink = new RecordingSink();
		collector.publish(new TickSnapshot(null, 17.5), sink);

		Assertions.assertEquals(List.of("minecraft.region_tps_min"), sink.names());
	}

	@Test
	void regressionARegionSampleThatStopsIsNotReportedAsZero() throws InterruptedException {
		AtomicInteger reads = new AtomicInteger();
		TickCollector ticks = new TickCollector(() -> CompletableFuture.completedFuture(
			new TickSnapshot(null, reads.getAndIncrement() == 0 ? 17.5 : null)));
		CountDownLatch thirdPublish = new CountDownLatch(3);
		RecordingSink sink = new RecordingSink();
		Collector<TickSnapshot> counted = new Collector<>() {
			@Override
			public CompletionStage<TickSnapshot> collect() {
				return ticks.collect();
			}

			@Override
			public void publish(TickSnapshot snapshot, MetricSink roundSink) {
				ticks.publish(snapshot, roundSink);
				thirdPublish.countDown();
			}
		};

		try (CollectorScheduler scheduler = new CollectorScheduler(sink)) {
			scheduler.register("ticks", counted, new CollectorOptions(true, Duration.ofMillis(1), Duration.ofSeconds(5), 2));
			Assertions.assertTrue(thirdPublish.await(5, TimeUnit.SECONDS));
		}

		Assertions.assertEquals(List.of("minecraft.region_tps_min"), sink.names());
	}

	@Test
	void testEveryTickDurationIsRecordedWhileAttached() {
		TickDurationListener listener = new TickDurationListener();
		List<Double> recorded = new ArrayList<>();
		listener.attach(recorded::add);

		listener.onTickEnd(new ServerTickEndEvent(1, 42.5, 0));
		listener.onTickEnd(new ServerTickEndEvent(2, 7.0, 0));
		listener.attach(null);
		listener.onTickEnd(new ServerTickEndEvent(3, 9.0, 0));

		Assertions.assertEquals(List.of(42.5, 7.0), recorded);
	}

	@Test
	void testGcCountersPublishOnlyTheIncreaseSinceTheLastRound() {
		List<GcCollector.Reading> readings = new ArrayList<>(List.of(new GcCollector.Reading("G1 Young Generation", 5, 100)));
		GcCollector collector = new GcCollector(() -> List.copyOf(readings));
		readings.set(0, new GcCollector.Reading("G1 Young Generation", 8, 130));
		RecordingSink first = new RecordingSink();
		RecordingSink second = new RecordingSink();

		collector.publish(collect(collector), first);
		collector.publish(collect(collector), second);

		Assertions.assertEquals(3.0, first.increase("minecraft.gc_collections", "G1 Young Generation"));
		Assertions.assertEquals(30.0, first.increase("minecraft.gc_time_ms", "G1 Young Generation"));
		Assertions.assertTrue(second.increments().isEmpty(), second.toString());
	}

	@Test
	void testUndefinedGcCountIsReadAsZeroInTheBaseline() {
		List<GcCollector.Reading> readings = new ArrayList<>(List.of(new GcCollector.Reading("ZGC", -1, -1)));
		GcCollector collector = new GcCollector(() -> List.copyOf(readings));
		readings.set(0, new GcCollector.Reading("ZGC", 4, 20));
		RecordingSink sink = new RecordingSink();

		collector.publish(collect(collector), sink);

		Assertions.assertEquals(4.0, sink.increase("minecraft.gc_collections", "ZGC"));
		Assertions.assertEquals(20.0, sink.increase("minecraft.gc_time_ms", "ZGC"));
	}

	@Test
	void testSymlinksAreNeverFollowed(@TempDir Path root) throws IOException {
		Path world = Files.createDirectories(root.resolve("world"));
		Files.createDirectories(world.resolve("region"));
		writeBytes(world.resolve("level.dat"), 10);
		writeBytes(world.resolve("region/r.0.0.mca"), 100);
		Path outside = writeBytes(root.resolve("outside.bin"), 5000);
		Files.createSymbolicLink(world.resolve("link.bin"), outside);
		Path linkedWorld = root.resolve("linked");
		Files.createSymbolicLink(linkedWorld, world);

		Map<String, Long> sizes = WorldSizeCollector.measure(Map.of("world", world, "linked", linkedWorld));

		Assertions.assertEquals(Map.of("world", 110L), sizes);
	}

	@Test
	void testBadAndNestedWorldFoldersDoNotDistortTheOthers(@TempDir Path root) throws IOException {
		Path outer = Files.createDirectories(root.resolve("world"));
		writeBytes(outer.resolve("level.dat"), 10);
		Path inner = Files.createDirectories(outer.resolve("inner"));
		writeBytes(inner.resolve("nested.dat"), 200);

		Map<String, Long> sizes = WorldSizeCollector.measure(Map.of("world", outer, "inner", inner, "ghost", root.resolve("missing")));

		Assertions.assertEquals(Map.of("world", 10L), sizes);
	}

	@Test
	void regressionWorldSizeMeasuresOnlyTheWorldsThatFitTheSeriesCap(@TempDir Path root) throws IOException {
		WorldTally tally = new WorldTally();
		for (int index = 0; index <= WorldCollector.MAX_WORLDS; index++) {
			String worldName = String.format("world%02d", index);
			Path folder = Files.createDirectories(root.resolve(worldName));
			writeBytes(folder.resolve("level.dat"), 10);
			tally.worldLoaded(worldName, folder);
		}

		Map<String, Long> sizes = collect(new WorldSizeCollector(tally));

		Assertions.assertEquals(WorldCollector.MAX_WORLDS, sizes.size());
		Assertions.assertTrue(sizes.containsKey("world00"));
		Assertions.assertFalse(sizes.containsKey(String.format("world%02d", WorldCollector.MAX_WORLDS)));
	}

	private static <T> T collect(Collector<T> collector) {
		return collector.collect().toCompletableFuture().join();
	}

	private static Path writeBytes(Path file, int size) throws IOException {
		Files.write(file, new byte[size]);
		return file;
	}

	/** Keeps every gauge in publish order, so tests can read what one round sent. */
	private static final class RecordingSink implements MetricSink {

		private final List<Reading> readings = new ArrayList<>();
		private final List<Reading> increments = new ArrayList<>();

		@Override
		public void gauge(String name, Map<String, String> labels, double value) {
			readings.add(new Reading(name, labels, value));
		}

		@Override
		public void counter(String name, Map<String, String> labels, double delta) {
			increments.add(new Reading(name, labels, delta));
		}

		/**
		 * Histograms are fed by the tick listener, never by a collector round, so a round that records one fails the test.
		 */
		@Override
		public void histogram(String name, Map<String, String> labels, double value) {
			throw new UnsupportedOperationException("no collector publishes a histogram into a round");
		}

		List<Reading> increments() {
			return increments;
		}

		List<String> names() {
			return readings.stream().map(Reading::name).toList();
		}

		/**
		 * Returns the sum of the counter increments with the given first label value.
		 *
		 * @param name the metric name
		 * @param labelValue the value of the first label
		 * @return the summed increments, or 0 when none matches
		 */
		double increase(String name, String labelValue) {
			return increments.stream()
				.filter((increment) -> increment.name().equals(name) && increment.labels().containsValue(labelValue))
				.mapToDouble(Reading::value)
				.sum();
		}
	}

	private record Reading(String name, Map<String, String> labels, double value) {
	}
}
