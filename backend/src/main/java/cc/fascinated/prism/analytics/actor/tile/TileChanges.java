package cc.fascinated.prism.analytics.actor.tile;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * What a revision adds to and takes from the counts of a kind.
 */
public final class TileChanges {
	private final Map<SeriesKey, Series> series = new HashMap<>();
	private long added;

	/**
	 * The tiles that count the same over time.
	 *
	 * @param family       what is counted
	 * @param scope        whether whole actors or the actors of one partition are counted, as in the actor tables
	 * @param partitionKey the partition, empty for whole actors
	 * @param selection    which sessions or days count
	 * @param split        which actors count
	 */
	public record SeriesKey(TileFamily family, int scope, String partitionKey, int selection, Split split) {
	}

	/**
	 * @param key the tiles that change
	 * @return takes their changes
	 */
	Series of(SeriesKey key) {
		return series.computeIfAbsent(key, (newKey) -> new Series());
	}

	/**
	 * Takes over the changes collected elsewhere, summed up first.
	 *
	 * @param others the changes, not used any more afterwards
	 */
	public void add(TileChanges others) {
		others.series.forEach((key, changed) -> changed.slots.forEach((slot, buffer) -> {
			Tile tile = buffer.toTile();
			Series mine = of(key);
			mine.slots.computeIfAbsent(slot, (newSlot) -> new TileBuffer()).add(tile);
			added += tile.size();
		}));
	}

	/**
	 * @return how many changes were added, which is about 16 bytes of memory each
	 */
	public long size() {
		return added;
	}

	public boolean isEmpty() {
		return added == 0;
	}

	void forEach(BiConsumer<SeriesKey, Map<Integer, TileBuffer>> consumer) {
		series.forEach((key, changed) -> consumer.accept(key, changed.slots));
	}

	/**
	 * The changes of one series.
	 */
	final class Series {
		private final Map<Integer, TileBuffer> slots = new HashMap<>();
		private int lastSlot;
		private TileBuffer last;

		void add(int slot, long item, long count) {
			if (last == null || slot != lastSlot) {
				last = slots.computeIfAbsent(slot, (newSlot) -> new TileBuffer());
				lastSlot = slot;
			}
			last.add(item, count);
			added++;
		}
	}
}
