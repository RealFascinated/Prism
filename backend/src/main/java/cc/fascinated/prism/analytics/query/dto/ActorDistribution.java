package cc.fascinated.prism.analytics.query.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * A distribution answer. Counts are actors. Fields a measure does not produce are left out. Every count and rate is null
 * when the data is not yet complete ({@code status} is not {@code ok}), never zero.
 *
 * @param measure         the distribution that was computed
 * @param status          {@code ok}, {@code building} while the kind's history is backfilling, or {@code partial} when no day is settled yet
 * @param edges           lower edges of the buckets in milliseconds, ascending; bucket {@code i} covers {@code [edges[i], edges[i+1])} and the last is open-ended
 * @param counts          actors per bucket, aligned with {@code edges}
 * @param eligible        actors the buckets or the rate describe
 * @param censored        first sessions that began before the retained history and are left out
 * @param estimated       settled first sessions whose close time is estimated, so their length is approximate
 * @param pending         starts whose outcome is not known yet: open or pending first sessions, or settled ones whose seven-day follow-up is still open
 * @param noSecond        mature first sessions with no second session within seven days
 * @param dropped         settled first sessions that were under ten minutes long
 * @param earlyDropoffRate {@code dropped} divided by {@code eligible}; null when no first session is eligible
 * @param grid            activity grid cells, one per weekday and UTC hour
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ActorDistribution(
	@JsonProperty("measure") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String measure,
	@JsonProperty("status") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"ok", "building", "partial"}) String status,
	@JsonProperty("edges") @Schema(description = "Ascending lower edges in milliseconds. The last bucket is open-ended.") List<Long> edges,
	@JsonProperty("counts") @Schema(description = "Actors per bucket, aligned with `edges`.") List<Long> counts,
	@JsonProperty("eligible") Long eligible,
	@JsonProperty("censored") Long censored,
	@JsonProperty("estimated") Long estimated,
	@JsonProperty("pending") Long pending,
	@JsonProperty("no_second") Long noSecond,
	@JsonProperty("dropped") Long dropped,
	@JsonProperty("early_dropoff_rate") Double earlyDropoffRate,
	@JsonProperty("grid") List<ActivityGridCell> grid) {
}
