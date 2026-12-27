package cc.fascinated.prism.analytics.query.dto.actor;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The distribution to compute. Used with the {@code actors} source, without an aggregation, and answered in the response's
 * {@code distribution}. Not allowed on dashboards.
 *
 * @param measure   the distribution to compute
 * @param eventName the event an event-count or streak measure counts; not allowed with the other measures
 */
public record ActorDistributionRequest(
	@JsonProperty("measure") @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
		allowableValues = {"first_session_ms_buckets", "early_dropoff", "second_session_gap_ms", "playtime_ms_buckets", "activity_grid", "event_count_per_actor_buckets", "event_streak_days_buckets"},
		description = "`first_session_ms_buckets` buckets each actor's first session by its connected length. `early_dropoff` counts first sessions shorter than ten minutes. `second_session_gap_ms` buckets the gap from a first session's end to the next session, over a seven-day follow-up. `playtime_ms_buckets` buckets each actor's connected time in the window. `activity_grid` counts active actors per weekday and UTC hour. `event_count_per_actor_buckets` buckets how many times each actor sent `event_name` in the window (1, 2, 3-5, 6-10, 11-30, 31+). `event_streak_days_buckets` buckets each actor's longest run of consecutive UTC days with `event_name` in the window (1, 2-3, 4-7, 8-14, 15-30, 31+).")
	String measure,
	@OptionalProperty @JsonProperty("event_name") @Schema(maxLength = 128, description = "Required by `event_count_per_actor_buckets` and `event_streak_days_buckets`, not allowed otherwise. The event to count.") String eventName) {
}
