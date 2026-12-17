package cc.fascinated.prism.minecraft.paper.collector;

import cc.fascinated.prism.client.collector.Collector;
import cc.fascinated.prism.client.collector.CollectorOptions;
import cc.fascinated.prism.client.collector.CollectorScheduler;
import cc.fascinated.prism.client.collector.CollectorStatus;
import cc.fascinated.prism.client.collector.MetricSink;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Predicate;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class CollectorTest {

	private static final long AWAIT_MILLIS = 5_000;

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
	void testEntityTransferMovesTheCountBetweenWorlds() {
		WorldTally tally = new WorldTally();
		tally.worldLoaded("overworld", Path.of("overworld"));
		tally.worldLoaded("nether", Path.of("nether"));
		tally.entityAdded("overworld", null);
		tally.entityRemoved("overworld", null);
		tally.entityAdded("nether", null);

		WorldTally.Snapshot snapshot = tally.snapshot();
		Assertions.assertEquals(0, snapshot.worlds().get("overworld").entities());
		Assertions.assertEquals(1, snapshot.worlds().get("nether").entities());
		Assertions.assertEquals(1, snapshot.loadedEntities());
	}

	@Test
	void testUnloadedWorldDisappearsWithOneZeroAndIsNotRepeated() {
		WorldTally tally = new WorldTally();
		tally.worldLoaded("arena", Path.of("arena"));
		tally.chunkLoaded("arena");
		tally.entityAdded("arena", null);
		WorldCollector collector = new WorldCollector(tally);
		RecordingSink sink = new RecordingSink();

		collector.publish(collect(collector), sink);
		tally.worldUnloaded("arena");
		RecordingSink afterUnload = new RecordingSink();
		collector.publish(collect(collector), afterUnload);
		RecordingSink later = new RecordingSink();
		collector.publish(collect(collector), later);

		Assertions.assertEquals(1.0, sink.value("minecraft.world_chunks", "arena"));
		Assertions.assertEquals(0.0, afterUnload.value("minecraft.world_chunks", "arena"));
		Assertions.assertEquals(0.0, afterUnload.value("minecraft.world_entities", "arena"));
		Assertions.assertTrue(later.named("minecraft.world_chunks").isEmpty(), later.toString());
	}

	@Test
	void testDisappearingMobsPublishZeroOnce() {
		WorldTally tally = new WorldTally();
		tally.worldLoaded("world", Path.of("world"));
		tally.entityAdded("world", "zombie");
		tally.entityAdded("world", "zombie");
		tally.entityAdded("world", "bat");
		MobCollector collector = new MobCollector(tally, 64);
		RecordingSink first = new RecordingSink();
		RecordingSink second = new RecordingSink();
		RecordingSink third = new RecordingSink();

		collector.publish(collect(collector), first);
		tally.entityRemoved("world", "zombie");
		tally.entityRemoved("world", "zombie");
		tally.entityRemoved("world", "bat");
		collector.publish(collect(collector), second);
		collector.publish(collect(collector), third);

		Assertions.assertEquals(2.0, first.value("minecraft.mobs", "zombie"));
		Assertions.assertEquals(0.0, second.value("minecraft.mobs", "zombie"));
		Assertions.assertEquals(0.0, second.value("minecraft.mobs", "bat"));
		Assertions.assertTrue(third.named("minecraft.mobs").isEmpty(), third.toString());
	}

	@Test
	void testMobTypesAreChosenInAFixedOrderAndTheRestSumAsOther() {
		Map<String, Long> counts = Map.of("zombie", 5L, "cow", 2L, "skeleton", 1L, "bat", 3L, "creeper", 4L);

		Map<String, Long> summary = MobCollector.summarize(counts, 3);

		Assertions.assertEquals(Map.of("zombie", 5L, "skeleton", 1L, "creeper", 4L, "other", 5L), summary);
	}

	@Test
	void testTickReadingSkipsMissingValuesAndNeverWaits() {
		TickReader pending = () -> new CompletableFuture<>();
		TickCollector collector = new TickCollector(pending);
		CompletionStage<TickSnapshot> stage = collector.collect();
		Assertions.assertFalse(stage.toCompletableFuture().isDone());

		RecordingSink sink = new RecordingSink();
		collector.publish(new TickSnapshot(null, null, 17.5), sink);

		Assertions.assertEquals(List.of("minecraft.region_tps_min"), sink.names());
	}

	@Test
	void testWorldSizeCountsRegularFilesOnly(@TempDir Path root) throws IOException {
		Path world = Files.createDirectories(root.resolve("world"));
		Files.createDirectories(world.resolve("region"));
		writeBytes(world.resolve("level.dat"), 10);
		writeBytes(world.resolve("region/r.0.0.mca"), 100);
		Path outside = writeBytes(root.resolve("outside.bin"), 5000);
		Files.createSymbolicLink(world.resolve("link.bin"), outside);

		Map<String, Long> sizes = WorldSizeCollector.measure(Map.of("world", world));

		Assertions.assertEquals(Map.of("world", 110L), sizes);
	}

	@Test
	void testSymlinkedWorldFolderIsSkipped(@TempDir Path root) throws IOException {
		Path world = Files.createDirectories(root.resolve("world"));
		writeBytes(world.resolve("level.dat"), 10);
		Path link = root.resolve("linked");
		Files.createSymbolicLink(link, world);

		Assertions.assertTrue(WorldSizeCollector.measure(Map.of("linked", link)).isEmpty());
	}

	@Test
	void testMissingWorldFolderIsSkippedAsAFailedScan(@TempDir Path root) throws IOException {
		Path world = Files.createDirectories(root.resolve("world"));
		writeBytes(world.resolve("level.dat"), 10);

		Map<String, Long> sizes = WorldSizeCollector.measure(Map.of("world", world, "ghost", root.resolve("missing")));

		Assertions.assertEquals(Map.of("world", 10L), sizes);
	}

	@Test
	void testNestedWorldFolderIsMeasuredOnlyOnItsOwn(@TempDir Path root) throws IOException {
		Path outer = Files.createDirectories(root.resolve("world"));
		writeBytes(outer.resolve("level.dat"), 10);
		Path inner = Files.createDirectories(outer.resolve("inner"));
		writeBytes(inner.resolve("nested.dat"), 200);

		Map<String, Long> sizes = WorldSizeCollector.measure(Map.of("world", outer, "inner", inner));

		Assertions.assertEquals(Map.of("world", 10L), sizes);
	}

	@Test
	void testSaturatedSeriesAreReportedAsAFailure() {
		WorldTally tally = new WorldTally();
		tally.worldLoaded("world", Path.of("world"));
		for (String type : List.of("bat", "cow", "pig", "sheep", "wolf")) {
			tally.entityAdded("world", type);
		}
		RecordingSink sink = new RecordingSink();
		try (CollectorScheduler scheduler = new CollectorScheduler(sink)) {
			scheduler.register("mobs", new MobCollector(tally, 5), new CollectorOptions(true, Duration.ofMinutes(1), Duration.ofSeconds(5), 2));

			CollectorStatus status = awaitStatus(scheduler, "mobs", (current) -> current.lastFailure() != null);

			Assertions.assertTrue(status.lastFailure().contains("beyond the series cap"), status.lastFailure());
		}
	}

	@Test
	void testLateCompletionIsDiscarded() throws InterruptedException {
		RecordingSink sink = new RecordingSink();
		Collector<String> slow = new Collector<>() {
			@Override
			public CompletionStage<String> collect() {
				return CompletableFuture.supplyAsync(() -> {
					try {
						Thread.sleep(400);
					} catch (InterruptedException interrupted) {
						Thread.currentThread().interrupt();
					}
					return "late";
				});
			}

			@Override
			public void publish(String snapshot, MetricSink target) {
				target.gauge("late.gauge", Map.of(), 1);
			}
		};
		try (CollectorScheduler scheduler = new CollectorScheduler(sink)) {
			scheduler.register("slow", slow, new CollectorOptions(true, Duration.ofMinutes(1), Duration.ofMillis(50), 10));

			CollectorStatus status = awaitStatus(scheduler, "slow", (current) -> current.lastFailure() != null);
			Assertions.assertTrue(status.lastFailure().contains("did not finish"), status.lastFailure());
			Thread.sleep(600);
		}
		Assertions.assertTrue(sink.named("late.gauge").isEmpty(), sink.toString());
	}

	@Test
	void testOnlineCountIsPublished() {
		RecordingSink sink = new RecordingSink();
		new OnlineCollector(() -> 7).publish(7, sink);

		Assertions.assertEquals(7.0, sink.value("minecraft.online", null));
	}

	private static <T> T collect(Collector<T> collector) {
		return collector.collect().toCompletableFuture().join();
	}

	private static Path writeBytes(Path file, int size) throws IOException {
		Files.write(file, new byte[size]);
		return file;
	}

	private static CollectorStatus awaitStatus(CollectorScheduler scheduler, String name, Predicate<CollectorStatus> condition) {
		long deadline = System.currentTimeMillis() + AWAIT_MILLIS;
		while (System.currentTimeMillis() < deadline) {
			for (CollectorStatus status : scheduler.statuses()) {
				if (status.name().equals(name) && condition.test(status)) {
					return status;
				}
			}
			try {
				Thread.sleep(10);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		Assertions.fail("collector '" + name + "' did not reach the expected state within " + AWAIT_MILLIS + " ms");
		return null;
	}

	/** Keeps every gauge in publish order, so tests can read what one round sent. */
	private static final class RecordingSink implements MetricSink {

		private final List<Reading> readings = new ArrayList<>();

		@Override
		public void gauge(String name, Map<String, String> labels, double value) {
			readings.add(new Reading(name, labels, value));
		}

		List<Reading> named(String name) {
			return readings.stream().filter((reading) -> reading.name().equals(name)).toList();
		}

		List<String> names() {
			return readings.stream().map(Reading::name).toList();
		}

		/**
		 * Returns the value of the gauge with the given first label value, or the only gauge with that name.
		 *
		 * @param name the metric name
		 * @param labelValue the value of the first label, or null for an unlabelled gauge
		 * @return the value, or NaN when no gauge matches
		 */
		double value(String name, String labelValue) {
			for (Reading reading : readings) {
				boolean matches = reading.name().equals(name)
					&& (labelValue == null ? reading.labels().isEmpty() : reading.labels().containsValue(labelValue));
				if (matches) {
					return reading.value();
				}
			}
			return Double.NaN;
		}
	}

	private record Reading(String name, Map<String, String> labels, double value) {
	}
}
