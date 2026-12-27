package cc.fascinated.prism.analytics.query.dto.retention;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The retention matrix to compute. Used with the {@code actors} source and the {@code retention_curve} aggregation.
 *
 * @param period         {@code day}, {@code week} (Monday to Sunday, UTC) or {@code month}; a week or month row needs the whole period inside the range
 * @param variant        {@code exact}, {@code rolling} or {@code survival}; see the response's {@code variant}
 * @param horizonDays    the last offset in days, 1 to 365
 * @param minimumCohort  smallest cohort that is reported; defaults to 20
 * @param split          an allowlisted acquisition dimension, or {@code dropped_off}; leave out for one group
 * @param filters        cohort filters, one per key
 */
public record CohortMatrixRequest(
	@JsonProperty("period") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"day", "week", "month"},
		description = "Cohort period: a UTC day, a Monday-start week or a calendar month.") String period,
	@JsonProperty("variant") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"exact", "rolling", "survival"},
		description = "`exact` counts actors active on day N. `rolling` counts actors active on any day from N to the horizon. `survival` counts actors active on every day from 0 to N.") String variant,
	@JsonProperty("horizon_days") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", maximum = "365",
		description = "Last offset in days, from 1 to 365.") Integer horizonDays,
	@OptionalProperty @JsonProperty("minimum_cohort") @Schema(minimum = "1", description = "Smallest cohort reported. Defaults to 20.") Integer minimumCohort,
	@OptionalProperty @JsonProperty("split") @Schema(maxLength = 64, description = "Splits the cohorts by a split key the project type allows, or `dropped_off`.") String split,
	@OptionalProperty @JsonProperty("filters") @Schema(description = "Cohort filters, one per key. Keys are the allowed split keys and `dropped_off`.") List<CohortMatrixFilter> filters) {
}
