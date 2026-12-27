package cc.fascinated.prism.analytics.query.dto.retention;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.List;

/**
 * One acquisition period of one split group.
 *
 * @param periodStart the first UTC day of the period
 * @param group       the split group: {@code all}, a split value, {@code other} for values below the ranking, {@code none} or
 *                    {@code unknown} for actors without a value, or {@code dropped}, {@code stayed} and {@code unknown} for {@code dropped_off}
 * @param entrants    actors in the cohort; null for a suppressed row
 * @param cells       one cell per offset from 0 to the horizon; empty for a suppressed row
 */
public record CohortMatrixRow(
	@JsonProperty("period_start") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date") LocalDate periodStart,
	@JsonProperty("group") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String group,
	@OptionalProperty @JsonProperty("entrants") Long entrants,
	@JsonProperty("suppressed") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean suppressed,
	@JsonProperty("cells") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CohortMatrixCell> cells) {
}
