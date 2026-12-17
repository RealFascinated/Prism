package cc.fascinated.prism.analytics.actor.service;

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
		List<Range> sorted = ranges.stream()
			.filter((range) -> range.length() > 0)
			.sorted(Comparator.comparingLong(Range::start).thenComparingLong(Range::end))
			.toList();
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
		List<Range> remaining = normalize(ranges);
		for (Range hole : normalize(covered)) {
			List<Range> next = new ArrayList<>();
			for (Range range : remaining) {
				if (hole.end() <= range.start() || hole.start() >= range.end()) {
					next.add(range);
					continue;
				}
				if (range.start() < hole.start()) {
					next.add(new Range(range.start(), hole.start()));
				}
				if (hole.end() < range.end()) {
					next.add(new Range(hole.end(), range.end()));
				}
			}
			remaining = next;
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
		List<Range> overlaps = new ArrayList<>();
		for (Range leftRange : normalize(left)) {
			for (Range rightRange : normalize(right)) {
				long start = Math.max(leftRange.start(), rightRange.start());
				long end = Math.min(leftRange.end(), rightRange.end());
				if (start < end) {
					overlaps.add(new Range(start, end));
				}
			}
		}
		return normalize(overlaps);
	}

	/**
	 * @param ranges the ranges to measure; overlaps are counted once
	 * @return the number of milliseconds covered
	 */
	public static long totalLength(Collection<Range> ranges) {
		return normalize(ranges).stream().mapToLong(Range::length).sum();
	}
}
