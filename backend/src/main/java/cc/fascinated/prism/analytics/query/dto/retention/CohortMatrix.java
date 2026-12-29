package cc.fascinated.prism.analytics.query.dto.retention;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.List;

/**
 * A retention matrix answer. Counts are actors; fractions are {@code returned / eligible}.
 *
 * @param status          {@code ok}, {@code building} while the kind's history is being built, or {@code partial} when no day is settled yet
 * @param period          the cohort period
 * @param variant         the retention variant
 * @param horizonDays     the last offset
 * @param minimumCohort   the smallest cohort reported
 * @param split           the split key, or null
 * @param historyFrom     the first day with retained history; cohorts starting earlier are not reported
 * @param rows            one row per period and split group, in period then group order
 * @param suppressedRows  rows left out for falling below the minimum cohort
 * @param curve           the weighted curve: cells summed over the mature rows of every reported group, one per offset
 * @param kpis            the return KPIs for the offsets 1, 7 and 30 that the horizon covers
 */
public record CohortMatrix(
	@JsonProperty("status") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"ok", "building", "partial"}) String status,
	@JsonProperty("period") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String period,
	@JsonProperty("variant") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String variant,
	@JsonProperty("horizon_days") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int horizonDays,
	@JsonProperty("minimum_cohort") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int minimumCohort,
	@OptionalProperty @JsonProperty("split") String split,
	@JsonProperty("history_from") @Schema(format = "date") LocalDate historyFrom,
	@JsonProperty("rows") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CohortMatrixRow> rows,
	@JsonProperty("suppressed_rows") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long suppressedRows,
	@JsonProperty("curve") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CohortMatrixCell> curve,
	@JsonProperty("kpis") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<CohortMatrixCell> kpis) {
}
