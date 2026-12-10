package cc.fascinated.prism.analytics.ingest.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Ingest limits and windows, bound from {@code prism.ingest}. The defaults are the single place the
 * ingest limits are written down.
 *
 * @param maxEventsPerBatch        most items (events and metric points together) a single batch may carry
 * @param maxBodyBytes             largest accepted request body, measured after gzip decompression
 * @param maxPropertiesPerEvent    most properties a single event may carry
 * @param maxPropertyKeyLength     longest property key in characters
 * @param maxStringLength          longest string value (property values and actor ids) in characters
 * @param maxEventNameLength       longest event name in characters
 * @param maxTimestampAge          how far in the past a skew-corrected timestamp may be
 * @param maxTimestampFutureOffset how far in the future a skew-corrected timestamp may be
 * @param maxMetricNameLength      longest metric name in characters
 * @param maxLabelsPerMetric       most labels a single metric point may carry
 * @param maxLabelValueLength      longest label value in characters
 * @param maxMetricWindow          longest window a single metric point may cover
 * @param maxHistogramBuckets      most non-empty buckets a single histogram point may carry
 * @param maxSeriesPerMetric       most distinct label sets of one metric in a project; points beyond it are folded into
 *                                 the series labelled {@code __overflow__=true}. Concurrent batches can overshoot it
 *                                 slightly
 * @param maxSeriesPerProject      most metric series in a project over all metrics, enforced the same way
 */
@ConfigurationProperties("prism.ingest")
public record IngestProperties(
	@DefaultValue("500") int maxEventsPerBatch,
	@DefaultValue("1048576") int maxBodyBytes,
	@DefaultValue("64") int maxPropertiesPerEvent,
	@DefaultValue("128") int maxPropertyKeyLength,
	@DefaultValue("1024") int maxStringLength,
	@DefaultValue("128") int maxEventNameLength,
	@DefaultValue("7d") Duration maxTimestampAge,
	@DefaultValue("1h") Duration maxTimestampFutureOffset,
	@DefaultValue("128") int maxMetricNameLength,
	@DefaultValue("16") int maxLabelsPerMetric,
	@DefaultValue("256") int maxLabelValueLength,
	@DefaultValue("1h") Duration maxMetricWindow,
	@DefaultValue("512") int maxHistogramBuckets,
	@DefaultValue("1000") int maxSeriesPerMetric,
	@DefaultValue("20000") int maxSeriesPerProject) {
}
