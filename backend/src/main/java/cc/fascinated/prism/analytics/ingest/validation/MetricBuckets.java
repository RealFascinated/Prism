package cc.fascinated.prism.analytics.ingest.validation;

/**
 * The fixed histogram bucket scheme every client uses, so histograms of different clients and windows merge by adding
 * bucket counts. An observation {@code v > 0} falls in bucket {@code ceil(ln(v) / ln(GAMMA))}, which covers
 * {@code (GAMMA^(idx-1), GAMMA^idx]}; the relative error of a value read back from a bucket is about 1%.
 */
public final class MetricBuckets {

	public static final double GAMMA = 1.02;

	/**
	 * Gives the value that stands for a bucket when reading quantiles back.
	 *
	 * @param index the bucket index
	 * @return {@code 2 * GAMMA^idx / (GAMMA + 1)}, the point of the bucket with the smallest worst-case relative error
	 */
	public static double representativeValue(int index) {
		return 2 * Math.pow(GAMMA, index) / (GAMMA + 1);
	}
}
