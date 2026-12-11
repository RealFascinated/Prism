package cc.fascinated.prism.analytics.ingest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The outcome of one ingest batch.
 *
 * @param accepted           events accepted
 * @param rejected           events that were not accepted
 * @param acceptedMetrics    metric points accepted, including the overflowed ones
 * @param overflowedMetrics  accepted points whose label set was over the series limit and was merged into the
 *                           {@code __overflow__=true} series of its metric
 * @param rejectedMetrics    metric points that were not accepted
 */
public record IngestResponse(
	@JsonProperty("accepted") int accepted,
	@JsonProperty("rejected") List<RejectedEvent> rejected,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) @JsonProperty("accepted_metrics") int acceptedMetrics,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) @JsonProperty("overflowed_metrics") int overflowedMetrics,
	@Schema(requiredMode = Schema.RequiredMode.REQUIRED) @JsonProperty("rejected_metrics") List<RejectedMetric> rejectedMetrics) {
}
