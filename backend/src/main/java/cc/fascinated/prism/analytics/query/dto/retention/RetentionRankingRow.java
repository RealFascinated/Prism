package cc.fascinated.prism.analytics.query.dto.retention;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One acquisition group of a day 7 return ranking.
 *
 * @param group        the group label: a first-touch value, or an unknown, unattributed, other or incomplete group
 * @param status       {@code ranked}, {@code too_few}, {@code pending}, {@code unknown} or {@code missing}
 * @param rank         the 1-based position among ranked groups, or null for every other status
 * @param cohortSize   the group's settled and immature entrants, or null when unknown
 * @param retention    the group's day 7 return rate, or null when it has no settled cohort
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RetentionRankingRow(
	@JsonProperty("group") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String group,
	@JsonProperty("status") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"ranked", "too_few", "pending", "unknown", "missing"}) String status,
	@OptionalProperty @JsonProperty("rank") Integer rank,
	@OptionalProperty @JsonProperty("cohort_size") Long cohortSize,
	@OptionalProperty @JsonProperty("retention") Double retention) {
}
