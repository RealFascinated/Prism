package cc.fascinated.prism.analytics.ingest.validation.metric;

import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The fixed histogram bucket scheme every client uses, so histograms of different clients and windows merge by adding
 * bucket counts. An observation {@code v > 0} falls in bucket {@code ceil(ln(v) / ln(GAMMA))}, which covers
 * {@code (GAMMA^(idx-1), GAMMA^idx]}; the relative error of a value read back from a bucket is about 1%.
 */
public final class MetricBuckets {

	public static final double GAMMA = 1.02;

	private static final double LN_GAMMA = Math.log(GAMMA);

	/**
	 * Finds the bucket of an observation.
	 *
	 * @param value an observation above zero
	 * @return the index of the bucket that holds it
	 */
	public static int index(double value) {
		return (int) Math.ceil(Math.log(value) / LN_GAMMA);
	}

	/**
	 * Folds the lowest buckets into the lowest bucket that is kept, so at most {@code maxBuckets} remain and the total
	 * count is unchanged. Accuracy is lost only for the smallest values, the same rule the clients apply.
	 *
	 * @param buckets bucket index to count
	 * @param maxBuckets how many buckets may remain, at least one
	 * @return a new map with at most {@code maxBuckets} entries
	 */
	public static SortedMap<Integer, Long> collapse(SortedMap<Integer, Long> buckets, int maxBuckets) {
		TreeMap<Integer, Long> collapsed = new TreeMap<>(buckets);
		if (collapsed.size() <= maxBuckets) {
			return collapsed;
		}
		int lowestKept = collapsed.keySet().stream().skip(collapsed.size() - maxBuckets).findFirst().orElseThrow();
		long folded = 0;
		while (collapsed.firstKey() <= lowestKept) {
			folded += collapsed.pollFirstEntry().getValue();
		}
		collapsed.put(lowestKept, folded);
		return collapsed;
	}
}
