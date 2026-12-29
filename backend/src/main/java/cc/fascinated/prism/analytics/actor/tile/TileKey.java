package cc.fascinated.prism.analytics.actor.tile;

import cc.fascinated.prism.analytics.actor.tile.TileChanges.SeriesKey;
import java.util.Comparator;

/**
 * Names one tile of a build.
 *
 * @param series what it counts
 * @param slot   the stretch of time it is about
 */
record TileKey(SeriesKey series, int slot) implements Comparable<TileKey> {

	private static final Comparator<Split> BY_SPLIT = Comparator.comparing(Split::dimension).thenComparing(Split::origin)
		.thenComparing(Split::value).thenComparingInt(Split::firstEntry);
	private static final Comparator<SeriesKey> BY_SERIES = Comparator.comparing(SeriesKey::family)
		.thenComparingInt(SeriesKey::scope).thenComparing(SeriesKey::partitionKey).thenComparingInt(SeriesKey::selection)
		.thenComparing(SeriesKey::split, BY_SPLIT);
	private static final Comparator<TileKey> ORDER = Comparator.comparing(TileKey::series, BY_SERIES)
		.thenComparingInt(TileKey::slot);

	@Override
	public int compareTo(TileKey other) {
		return ORDER.compare(this, other);
	}
}
