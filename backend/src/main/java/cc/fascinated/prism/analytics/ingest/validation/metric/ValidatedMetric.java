package cc.fascinated.prism.analytics.ingest.validation.metric;

import java.time.Instant;
import java.util.SortedMap;

/**
 * A metric point that passed validation.
 *
 * @param index     position of the point in the request's {@code metrics} array
 * @param name      metric name
 * @param kind      counter, gauge or histogram
 * @param labels    labels sorted by key
 * @param start     skew-corrected window start
 * @param end       skew-corrected window end, always after {@code start}
 * @param value     counter increase, last gauge value, or histogram sum
 * @param histogram the histogram totals and buckets, {@code null} for a counter or gauge
 */
public record ValidatedMetric(int index, String name, MetricKind kind, SortedMap<String, String> labels,
	Instant start, Instant end, double value, ValidatedHistogram histogram) {
}
