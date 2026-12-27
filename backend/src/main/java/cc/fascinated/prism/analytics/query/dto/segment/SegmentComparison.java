package cc.fascinated.prism.analytics.query.dto.segment;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The answer to a segment comparison. Groups are empty unless the status is {@code ok}.
 *
 * @param status        {@code ok}, or why the answer is not ready: {@code building}, {@code partial} or {@code immature}
 * @param baselineDay   the baseline day, {@code YYYY-MM-DD}
 * @param outcomeDay    the day the return is read on, {@code YYYY-MM-DD}
 * @param minimumSample the smallest group that reports a return rate and a mean
 * @param groups        the {@code matched} and {@code unmatched} groups
 */
public record SegmentComparison(
	@JsonProperty("status") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"ok", "building", "partial", "immature"}) String status,
	@JsonProperty("baseline_day") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String baselineDay,
	@JsonProperty("outcome_day") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String outcomeDay,
	@JsonProperty("minimum_sample") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int minimumSample,
	@JsonProperty("groups") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Group> groups) {

	/**
	 * One group of the baseline.
	 *
	 * @param group           {@code matched} or {@code unmatched}
	 * @param size            the baseline actors in the group
	 * @param returned        the group's actors active on the outcome day; null when the group is below the minimum sample
	 * @param returnRate      {@code returned} divided by {@code size}; null when the group is below the minimum sample
	 * @param meanConnectedMs mean connected time per baseline actor over days one to seven, zero-time actors included; null
	 *                        when the group is below the minimum sample
	 * @param status          {@code ok}, or {@code suppressed} when the group is below the minimum sample
	 */
	@Schema(name = "SegmentComparisonGroup")
	public record Group(
		@JsonProperty("group") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"matched", "unmatched"}) String group,
		@JsonProperty("size") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long size,
		@OptionalProperty @JsonProperty("returned") Long returned,
		@OptionalProperty @JsonProperty("return_rate") Double returnRate,
		@OptionalProperty @JsonProperty("mean_connected_ms") Double meanConnectedMs,
		@JsonProperty("status") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"ok", "suppressed"}) String status) {
	}
}
