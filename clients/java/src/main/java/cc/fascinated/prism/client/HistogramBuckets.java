package cc.fascinated.prism.client;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * The fixed histogram bucket scheme shared with the other Prism clients: a positive value lands in
 * bucket {@code ceil(ln(value) / ln(1.02))}, anything else is counted separately as zero. The
 * constants are part of the wire format and must never change.
 */
final class HistogramBuckets {

	static final double GAMMA = 1.02;
	private static final double LN_GAMMA = Math.log(GAMMA);

	private HistogramBuckets() {
	}

	/**
	 * @param value a value above zero
	 * @return the index of the bucket holding the value
	 */
	static int index(double value) {
		return (int) Math.ceil(Math.log(value) / LN_GAMMA);
	}

	/**
	 * @param index a bucket index
	 * @return the value the bucket stands for, within 1% of every value inside it
	 */
	static double representative(int index) {
		return 2 * Math.pow(GAMMA, index) / (GAMMA + 1);
	}

	/**
	 * Folds the lowest buckets into the lowest bucket that is kept, so at most {@code maxBuckets}
	 * remain. Accuracy is lost only for the smallest values.
	 *
	 * @param buckets bucket index to count
	 * @param maxBuckets how many buckets may remain
	 * @return a new map with at most {@code maxBuckets} entries and the same total count
	 */
	static Map<Integer, Long> collapse(Map<Integer, Long> buckets, int maxBuckets) {
		if (buckets.size() <= maxBuckets) {
			return new HashMap<>(buckets);
		}
		TreeSet<Integer> sorted = new TreeSet<>(buckets.keySet());
		int skip = sorted.size() - maxBuckets;
		int lowestKept = sorted.stream().skip(skip).findFirst().orElseThrow();
		Map<Integer, Long> collapsed = new HashMap<>();
		long folded = 0;
		for (int index : sorted) {
			long count = buckets.get(index);
			if (index <= lowestKept) {
				folded += count;
			} else {
				collapsed.put(index, count);
			}
		}
		collapsed.put(lowestKept, folded);
		return collapsed;
	}
}
