package cc.fascinated.prism.analytics.query.dto.actor;

import cc.fascinated.prism.analytics.query.dto.activity.ActivityGridCell;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * A distribution answer. Counts are actors. Fields a measure does not produce are left out. Every count and rate is null
 * when the data is not yet complete ({@code status} is not {@code ok}), never zero.
 *
 * @param measure         the distribution that was computed
 * @param status          {@code ok}, {@code building} while the kind's history is being built, or {@code partial} when no day is settled yet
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
	@OptionalProperty @JsonProperty("edges") @Schema(description = "Ascending lower edges in milliseconds. The last bucket is open-ended.") List<Long> edges,
	@OptionalProperty @JsonProperty("counts") @Schema(description = "Actors per bucket, aligned with `edges`.") List<Long> counts,
	@OptionalProperty @JsonProperty("eligible") Long eligible,
	@OptionalProperty @JsonProperty("censored") Long censored,
	@OptionalProperty @JsonProperty("estimated") Long estimated,
	@OptionalProperty @JsonProperty("pending") Long pending,
	@OptionalProperty @JsonProperty("no_second") Long noSecond,
	@OptionalProperty @JsonProperty("dropped") Long dropped,
	@OptionalProperty @JsonProperty("early_dropoff_rate") Double earlyDropoffRate,
	@OptionalProperty @JsonProperty("grid") List<ActivityGridCell> grid) {
}
