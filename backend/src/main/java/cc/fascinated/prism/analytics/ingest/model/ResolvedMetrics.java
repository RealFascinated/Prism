package cc.fascinated.prism.analytics.ingest.model;

import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import cc.fascinated.prism.analytics.ingest.validation.metric.ValidatedMetric;
import java.util.Collection;
import java.util.List;

/**
 * The points of a batch after each was assigned to a series.
 *
 * @param points     the points to store, in request order, each with the fingerprint of the series it is stored under
 * @param series     every series the points belong to, once each
 * @param overflowed how many points were stored in the overflow series of their metric
 * @param rejected   points refused while resolving series
 */
public record ResolvedMetrics(List<ResolvedPoint> points, Collection<MetricSeries> series, int overflowed,
	List<RejectedMetric> rejected) {

	/**
	 * A point and the series it is stored under.
	 *
	 * @param metric      the validated point
	 * @param fingerprint fingerprint of the series; differs from the point's own labels when it overflowed
	 */
	public record ResolvedPoint(ValidatedMetric metric, long fingerprint) {
	}
}
