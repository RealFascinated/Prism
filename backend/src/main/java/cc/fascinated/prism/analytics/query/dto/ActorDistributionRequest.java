package cc.fascinated.prism.analytics.query.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The distribution to compute. Used with the {@code actors} source, without an aggregation, and answered in the response's
 * {@code distribution}. Not allowed on dashboards.
 *
 * @param measure the distribution to compute
 */
public record ActorDistributionRequest(
	@JsonProperty("measure") @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
		allowableValues = {"first_session_ms_buckets", "early_dropoff", "second_session_gap_ms", "playtime_ms_buckets", "activity_grid"},
		description = "`first_session_ms_buckets` buckets each actor's first session by its connected length. `early_dropoff` counts first sessions shorter than ten minutes. `second_session_gap_ms` buckets the gap from a first session's end to the next session, over a seven-day follow-up. `playtime_ms_buckets` buckets each actor's connected time in the window. `activity_grid` counts active actors per weekday and UTC hour.")
	String measure) {
}
