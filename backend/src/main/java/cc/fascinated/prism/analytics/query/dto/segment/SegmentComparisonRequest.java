package cc.fascinated.prism.analytics.query.dto.segment;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The comparison to compute. The baseline is the actors that sent {@code baseline} on the baseline day. They are split into
 * {@code matched}, who also sent {@code split} that day, and {@code unmatched}, who did not.
 *
 * @param baselineDay the UTC day the baseline is taken from, as {@code YYYY-MM-DD}
 * @param baseline    the event that puts an actor in the baseline
 * @param split       the event that puts a baseline actor in the matched group
 */
public record SegmentComparisonRequest(
	@JsonProperty("baseline_day") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date",
		description = "The UTC day the baseline is taken from. Returns are read on the seventh day after it, and connected time on days one to seven.") String baselineDay,
	@JsonProperty("baseline") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The event that puts an actor in the baseline on the baseline day.") SegmentComparisonEvent baseline,
	@JsonProperty("split") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The event that puts a baseline actor in the matched group on the baseline day.") SegmentComparisonEvent split) {
}
