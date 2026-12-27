package cc.fascinated.prism.analytics.ingest.validation.metric;

import java.util.SortedMap;

/**
 * A histogram point whose totals and buckets passed validation.
 *
 * @param count   observations in the window; equals {@code zero} plus the sum of the bucket counts
 * @param sum     sum of the observations
 * @param min     smallest observation
 * @param max     largest observation
 * @param zero    observations that were zero or negative
 * @param buckets non-empty buckets by index, see {@link MetricBuckets}
 */
public record ValidatedHistogram(long count, double sum, double min, double max, long zero,
	SortedMap<Integer, Long> buckets) {
}
