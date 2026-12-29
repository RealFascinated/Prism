package cc.fascinated.prism.analytics.actor.tile;

import java.util.Arrays;

/**
 * The counts of one slot: items in ascending order, each with a count that is not zero.
 */
public final class Tile {

	public static final Tile EMPTY = new Tile(new long[0], new long[0], 0);

	private final long[] items;
	private final long[] counts;
	private final int size;

	/**
	 * @param items  the items, ascending and each once
	 * @param counts the count of each, none of them zero
	 * @param size   how many there are
	 */
	Tile(long[] items, long[] counts, int size) {
		this.items = items;
		this.counts = counts;
		this.size = size;
	}

	public int size() {
		return size;
	}

	public long item(int index) {
		return items[index];
	}

	public long count(int index) {
		return counts[index];
	}

	/**
	 * @param item an item
	 * @return its count, 0 without one
	 */
	public long countOf(long item) {
		int found = Arrays.binarySearch(items, 0, size, item);
		return found < 0 ? 0 : counts[found];
	}

	/**
	 * Adds up two tiles.
	 *
	 * @param other the tile to add
	 * @return the sums, without the items that came to zero
	 */
	Tile plus(Tile other) {
		if (size == 0) {
			return other;
		}
		if (other.size == 0) {
			return this;
		}
		long[] mergedItems = new long[size + other.size];
		long[] mergedCounts = new long[size + other.size];
		int merged = 0;
		int left = 0;
		int right = 0;
		while (left < size || right < other.size) {
			long item = Math.min(left < size ? items[left] : Long.MAX_VALUE,
				right < other.size ? other.items[right] : Long.MAX_VALUE);
			long count = 0;
			if (left < size && items[left] == item) {
				count += counts[left++];
			}
			if (right < other.size && other.items[right] == item) {
				count += other.counts[right++];
			}
			if (count != 0) {
				mergedItems[merged] = item;
				mergedCounts[merged++] = count;
			}
		}
		return new Tile(mergedItems, mergedCounts, merged);
	}

	/**
	 * Replaces everything in a range of items.
	 *
	 * @param from        the first item of the range
	 * @param until       the item after the range
	 * @param replacement what the range holds from now on
	 * @return the tile with the replacement
	 */
	Tile replacing(long from, long until, Tile replacement) {
		int start = lowerBound(from);
		int end = lowerBound(until);
		int length = start + replacement.size + size - end;
		long[] newItems = Arrays.copyOf(items, Math.max(length, start));
		long[] newCounts = Arrays.copyOf(counts, Math.max(length, start));
		System.arraycopy(replacement.items, 0, newItems, start, replacement.size);
		System.arraycopy(replacement.counts, 0, newCounts, start, replacement.size);
		System.arraycopy(items, end, newItems, start + replacement.size, size - end);
		System.arraycopy(counts, end, newCounts, start + replacement.size, size - end);
		return new Tile(newItems, newCounts, length);
	}

	private int lowerBound(long item) {
		int found = Arrays.binarySearch(items, 0, size, item);
		return found >= 0 ? found : -found - 1;
	}

	/**
	 * @return the tile as it is stored: the distance of each item to the one before and its count, as variable length numbers
	 */
	byte[] encode() {
		byte[] bytes = new byte[size * 2 * Varints.MOST_BYTES];
		int length = 0;
		long before = 0;
		for (int index = 0; index < size; index++) {
			length = Varints.write(bytes, length, items[index] - before);
			length = Varints.write(bytes, length, counts[index] << 1 ^ counts[index] >> Long.SIZE - 1);
			before = items[index];
		}
		return Arrays.copyOf(bytes, length);
	}

	/**
	 * @param bytes a stored tile
	 * @return the tile
	 */
	static Tile decode(byte[] bytes) {
		int size = Varints.count(bytes) / 2;
		long[] items = new long[size];
		long[] counts = new long[size];
		int position = 0;
		long item = 0;
		for (int index = 0; index < size; index++) {
			item += Varints.read(bytes, position);
			position += Varints.length(bytes, position);
			long count = Varints.read(bytes, position);
			position += Varints.length(bytes, position);
			items[index] = item;
			counts[index] = count >>> 1 ^ -(count & 1);
		}
		return new Tile(items, counts, size);
	}
}
