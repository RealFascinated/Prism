package cc.fascinated.prism.minecraft.paper.collector;

import cc.fascinated.prism.client.collector.Collector;
import cc.fascinated.prism.client.collector.MetricSink;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Publishes loaded chunks and entities, in total and per world. */
final class WorldCollector implements Collector<WorldTally.Snapshot> {

	/** The most worlds with their own series; the rest are left out so the series budget holds. */
	static final int MAX_WORLDS = 32;

	private static final String LOADED_CHUNKS = "minecraft.loaded_chunks";
	private static final String ENTITIES = "minecraft.entities";
	private static final String WORLD_CHUNKS = "minecraft.world_chunks";
	private static final String WORLD_ENTITIES = "minecraft.world_entities";
	private static final String WORLD_LABEL = "world";

	private final WorldTally tally;

	/**
	 * Creates the collector.
	 *
	 * @param tally the counts the world listener keeps
	 */
	WorldCollector(WorldTally tally) {
		this.tally = tally;
	}

	@Override
	public CompletionStage<WorldTally.Snapshot> collect() {
		return CompletableFuture.completedFuture(tally.snapshot());
	}

	@Override
	public void publish(WorldTally.Snapshot snapshot, MetricSink sink) {
		sink.gauge(LOADED_CHUNKS, Map.of(), snapshot.loadedChunks());
		sink.gauge(ENTITIES, Map.of(), snapshot.loadedEntities());
		int publishedWorlds = 0;
		for (Map.Entry<String, WorldTally.WorldTotals> world : snapshot.worlds().entrySet()) {
			if (publishedWorlds == MAX_WORLDS) {
				break;
			}
			Map<String, String> labels = Map.of(WORLD_LABEL, world.getKey());
			sink.gauge(WORLD_CHUNKS, labels, world.getValue().chunks());
			sink.gauge(WORLD_ENTITIES, labels, world.getValue().entities());
			publishedWorlds++;
		}
	}
}
