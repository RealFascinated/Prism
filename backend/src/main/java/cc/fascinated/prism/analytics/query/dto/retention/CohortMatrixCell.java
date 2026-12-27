package cc.fascinated.prism.analytics.query.dto.retention;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The outcome of one offset of a cohort, or of several cohorts summed.
 *
 * @param offset    days after each actor's first day
 * @param eligible  actors whose window is settled: {@code returned + lost}
 * @param returned  actors that returned by the offset
 * @param lost      settled actors that did not return
 * @param pending   actors whose window is still open and have not returned
 * @param fraction  {@code returned / eligible}, or null when a cohort is still pending, the eligible count is zero or it is below the minimum cohort
 */
public record CohortMatrixCell(
	@JsonProperty("offset") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int offset,
	@JsonProperty("eligible") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long eligible,
	@JsonProperty("returned") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long returned,
	@JsonProperty("lost") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long lost,
	@JsonProperty("pending") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long pending,
	@OptionalProperty @JsonProperty("fraction") @Schema(description = "Null when unavailable, never zero for an empty denominator.") Double fraction) {
}
