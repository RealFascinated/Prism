package cc.fascinated.prism.minecraft.paper.collector;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Counts loaded chunks and entities per world from load and unload events, so no reading ever scans a world. Every
 * method is called from the thread that owns the event; the short synchronized sections keep the counts consistent
 * across regions on Folia. A removal for a world that is not tracked is ignored, so a late event never makes a count
 * negative.
 */
public final class WorldTally {

	private final Map<String, Counts> worlds = new HashMap<>();
	private final Map<String, Path> worldFolders = new HashMap<>();

	/** The chunk, entity and mob counts of one world. */
	private static final class Counts {

		private long chunks;
		private long entities;
		private final Map<String, Long> mobs = new HashMap<>();
	}

	/** A read of the counts, taken in one step. */
	public record Snapshot(long loadedChunks, long loadedEntities, Map<String, WorldTotals> worlds, Map<String, Long> mobsByType) {
	}

	/** The totals of one world. */
	public record WorldTotals(long chunks, long entities) {
	}

	/**
	 * Starts tracking a world and remembers its folder for the size reading.
	 *
	 * @param worldName the world's name
	 * @param folder the world's folder
	 */
	public synchronized void worldLoaded(String worldName, Path folder) {
		worlds.computeIfAbsent(worldName, (ignored) -> new Counts());
		worldFolders.put(worldName, folder);
	}

	/**
	 * Stops tracking a world, so it stops appearing in the readings.
	 *
	 * @param worldName the world's name
	 */
	public synchronized void worldUnloaded(String worldName) {
		worlds.remove(worldName);
		worldFolders.remove(worldName);
	}

	/**
	 * Counts a chunk that came into memory.
	 *
	 * @param worldName the chunk's world
	 */
	public synchronized void chunkLoaded(String worldName) {
		counts(worldName).chunks++;
	}

	/**
	 * Counts a chunk that left memory.
	 *
	 * @param worldName the chunk's world
	 */
	public synchronized void chunkUnloaded(String worldName) {
		Counts counts = worlds.get(worldName);
		if (counts != null && counts.chunks > 0) {
			counts.chunks--;
		}
	}

	/**
	 * Counts an entity that entered a world.
	 *
	 * @param worldName the entity's world
	 * @param mobType the mob's type key such as {@code zombie}, or null when the entity is not a mob
	 */
	public synchronized void entityAdded(String worldName, String mobType) {
		Counts counts = counts(worldName);
		counts.entities++;
		if (mobType != null) {
			counts.mobs.merge(mobType, 1L, Long::sum);
		}
	}

	/**
	 * Counts an entity that left a world. The entity moves between worlds as one removal and one addition.
	 *
	 * @param worldName the world the entity left
	 * @param mobType the mob's type key, or null when the entity is not a mob
	 */
	public synchronized void entityRemoved(String worldName, String mobType) {
		Counts counts = worlds.get(worldName);
		if (counts == null) {
			return;
		}
		if (counts.entities > 0) {
			counts.entities--;
		}
		if (mobType != null) {
			counts.mobs.computeIfPresent(mobType, (ignored, count) -> count > 1 ? count - 1 : null);
		}
	}

	/**
	 * Copies the current counts. Worlds and mob types are sorted by name, so every reading is in the same order.
	 *
	 * @return the snapshot
	 */
	public synchronized Snapshot snapshot() {
		long chunks = 0;
		long entities = 0;
		Map<String, WorldTotals> perWorld = new TreeMap<>();
		Map<String, Long> mobsByType = new TreeMap<>();
		for (Map.Entry<String, Counts> world : worlds.entrySet()) {
			Counts counts = world.getValue();
			chunks += counts.chunks;
			entities += counts.entities;
			perWorld.put(world.getKey(), new WorldTotals(counts.chunks, counts.entities));
			counts.mobs.forEach((type, count) -> mobsByType.merge(type, count, Long::sum));
		}
		return new Snapshot(chunks, entities, perWorld, mobsByType);
	}

	/**
	 * Copies the folders of the tracked worlds.
	 *
	 * @return the folder of each world, sorted by name
	 */
	public synchronized Map<String, Path> worldFolders() {
		return new TreeMap<>(worldFolders);
	}

	private Counts counts(String worldName) {
		return worlds.computeIfAbsent(worldName, (ignored) -> new Counts());
	}
}
