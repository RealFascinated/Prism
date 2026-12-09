package cc.fascinated.prism.analytics.ingest.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Ingest limits and windows, bound from {@code prism.ingest}. The defaults are the single place the plan's
 * "Ingest limits" are written down.
 *
 * @param maxEventsPerBatch        most events a single batch may carry
 * @param maxBodyBytes             largest accepted request body, measured after gzip decompression
 * @param maxPropertiesPerEvent    most properties a single event may carry
 * @param maxPropertyKeyLength     longest property key in characters
 * @param maxStringLength          longest string value (property values and actor ids) in characters
 * @param maxEventNameLength       longest event name in characters
 * @param maxTimestampAge          how far in the past a skew-corrected timestamp may be
 * @param maxTimestampFutureOffset how far in the future a skew-corrected timestamp may be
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
	@DefaultValue("1h") Duration maxTimestampFutureOffset) {
}
