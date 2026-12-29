package cc.fascinated.prism.analytics.actor.tile;

import java.util.Arrays;

/**
 * Collects changes of one tile in any order.
 */
final class TileBuffer {
	private static final int FIRST_CAPACITY = 8;
	private static final int LEAST_COMPACTED = 1024;

	private long[] items = new long[FIRST_CAPACITY];
	private long[] counts = new long[FIRST_CAPACITY];
	private int size;
	private boolean ascending = true;

	void add(long item, long count) {
		if (size == items.length) {
			grow();
		}
		ascending &= size == 0 || items[size - 1] < item;
		items[size] = item;
		counts[size++] = count;
	}

	void add(Tile tile) {
		for (int index = 0; index < tile.size(); index++) {
			add(tile.item(index), tile.count(index));
		}
	}

	private void grow() {
		if (size >= LEAST_COMPACTED) {
			Tile compacted = toTile();
			size = compacted.size();
			for (int index = 0; index < size; index++) {
				items[index] = compacted.item(index);
				counts[index] = compacted.count(index);
			}
			ascending = true;
		}
		if (size > items.length / 2) {
			items = Arrays.copyOf(items, items.length * 2);
			counts = Arrays.copyOf(counts, counts.length * 2);
		}
	}

	/**
	 * @return the sums of what was added, without the items that came to zero
	 */
	Tile toTile() {
		if (!ascending) {
			sort();
		}
		long[] summedItems = new long[size];
		long[] summedCounts = new long[size];
		int summed = 0;
		for (int index = 0; index < size;) {
			long item = items[index];
			long count = 0;
			while (index < size && items[index] == item) {
				count += counts[index++];
			}
			if (count != 0) {
				summedItems[summed] = item;
				summedCounts[summed++] = count;
			}
		}
		return new Tile(summedItems, summedCounts, summed);
	}

	/**
	 * Sorts both arrays by item. Runs that are already in order, which is how most items arrive, are merged as they are.
	 */
	private void sort() {
		long[] sourceItems = Arrays.copyOf(items, size);
		long[] sourceCounts = Arrays.copyOf(counts, size);
		long[] targetItems = new long[size];
		long[] targetCounts = new long[size];
		int runs;
		do {
			runs = 0;
			int written = 0;
			int left = 0;
			while (left < size) {
				int right = endOfRun(sourceItems, left);
				int end = right < size ? endOfRun(sourceItems, right) : right;
				int middle = right;
				while (left < middle || right < end) {
					boolean fromLeft = right >= end || left < middle && sourceItems[left] <= sourceItems[right];
					int taken = fromLeft ? left++ : right++;
					targetItems[written] = sourceItems[taken];
					targetCounts[written++] = sourceCounts[taken];
				}
				left = end;
				runs++;
			}
			long[] swappedItems = sourceItems;
			long[] swappedCounts = sourceCounts;
			sourceItems = targetItems;
			sourceCounts = targetCounts;
			targetItems = swappedItems;
			targetCounts = swappedCounts;
		} while (runs > 1);
		System.arraycopy(sourceItems, 0, items, 0, size);
		System.arraycopy(sourceCounts, 0, counts, 0, size);
	}

	private int endOfRun(long[] values, int start) {
		int end = start + 1;
		while (end < size && values[end - 1] <= values[end]) {
			end++;
		}
		return end;
	}
}
