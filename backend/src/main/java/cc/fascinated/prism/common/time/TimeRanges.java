package cc.fascinated.prism.common.time;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * Interval arithmetic over half-open epoch-millisecond ranges {@code [start, end)}. Overlapping and touching ranges
 * merge, so a millisecond covered by two ranges is counted once.
 */
public final class TimeRanges {

	/**
	 * A half-open range {@code [start, end)} in epoch milliseconds.
	 *
	 * @param start the first millisecond covered
	 * @param end the millisecond after the last one covered
	 */
	public record Range(long start, long end) {

		public Range {
			if (end < start) {
				throw new IllegalArgumentException("range end " + end + " is before its start " + start);
			}
		}

		public long length() {
			return end - start;
		}
	}

	/**
	 * Sorts the ranges, drops empty ones and merges overlapping or adjacent ones.
	 *
	 * @param ranges the ranges in any order
	 * @return disjoint, non-touching, non-empty ranges in ascending order
	 */
	public static List<Range> normalize(Collection<Range> ranges) {
		if (ranges.isEmpty()) {
			return List.of();
		}
		List<Range> sorted = new ArrayList<>(ranges.size());
		for (Range range : ranges) {
			if (range.length() > 0) {
				sorted.add(range);
			}
		}
		if (sorted.isEmpty()) {
			return List.of();
		}
		sorted.sort(Comparator.comparingLong(Range::start).thenComparingLong(Range::end));
		List<Range> merged = new ArrayList<>();
		for (Range range : sorted) {
			int lastIndex = merged.size() - 1;
			if (lastIndex >= 0 && range.start() <= merged.get(lastIndex).end()) {
				Range previous = merged.get(lastIndex);
				merged.set(lastIndex, new Range(previous.start(), Math.max(previous.end(), range.end())));
			} else {
				merged.add(range);
			}
		}
		return List.copyOf(merged);
	}

	/**
	 * Removes every millisecond covered by {@code covered} from {@code ranges}.
	 *
	 * @param ranges the ranges to trim
	 * @param covered the ranges already taken
	 * @return what is left of {@code ranges}, normalized
	 */
	public static List<Range> subtract(Collection<Range> ranges, Collection<Range> covered) {
		List<Range> normalized = normalize(ranges);
		List<Range> holes = normalize(covered);
		if (normalized.isEmpty() || holes.isEmpty()) {
			return normalized;
		}
		List<Range> remaining = new ArrayList<>();
		int holeIndex = 0;
		for (Range range : normalized) {
			long start = range.start();
			long end = range.end();
			while (holeIndex < holes.size() && holes.get(holeIndex).end() <= start) {
				holeIndex++;
			}
			int cursor = holeIndex;
			while (cursor < holes.size() && holes.get(cursor).start() < end) {
				Range hole = holes.get(cursor);
				if (hole.start() > start) {
					remaining.add(new Range(start, Math.min(end, hole.start())));
				}
				start = Math.max(start, hole.end());
				if (start >= end) {
					break;
				}
				cursor++;
			}
			holeIndex = cursor;
			if (start < end) {
				remaining.add(new Range(start, end));
			}
		}
		return List.copyOf(remaining);
	}

	/**
	 * Keeps only the milliseconds covered by both sets.
	 *
	 * @param left the first set of ranges
	 * @param right the second set of ranges
	 * @return the overlap, normalized
	 */
	public static List<Range> intersect(Collection<Range> left, Collection<Range> right) {
		List<Range> first = normalize(left);
		List<Range> second = normalize(right);
		if (first.isEmpty() || second.isEmpty()) {
			return List.of();
		}
		List<Range> overlaps = new ArrayList<>();
		int firstIndex = 0;
		int secondIndex = 0;
		while (firstIndex < first.size() && secondIndex < second.size()) {
			Range leftRange = first.get(firstIndex);
			Range rightRange = second.get(secondIndex);
			long start = Math.max(leftRange.start(), rightRange.start());
			long end = Math.min(leftRange.end(), rightRange.end());
			if (start < end) {
				overlaps.add(new Range(start, end));
			}
			if (leftRange.end() <= rightRange.end()) {
				firstIndex++;
			} else {
				secondIndex++;
			}
		}
		return List.copyOf(overlaps);
	}

	/**
	 * @param ranges the ranges to measure; overlaps are counted once
	 * @return the number of milliseconds covered
	 */
	public static long totalLength(Collection<Range> ranges) {
		return normalize(ranges).stream().mapToLong(Range::length).sum();
	}
}
