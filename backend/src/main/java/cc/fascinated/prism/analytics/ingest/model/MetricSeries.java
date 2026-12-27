package cc.fascinated.prism.analytics.ingest.model;

import cc.fascinated.prism.analytics.ingest.validation.metric.MetricFingerprints;
import cc.fascinated.prism.analytics.ingest.validation.metric.MetricKind;
import java.util.SortedMap;

/**
 * One series a batch writes to.
 *
 * @param metric      metric name
 * @param fingerprint hash of the name and labels, see {@code MetricFingerprints}
 * @param kind        kind of the series
 * @param labels      the labels, sorted by key
 */
public record MetricSeries(String metric, long fingerprint, MetricKind kind, SortedMap<String, String> labels) {
}
