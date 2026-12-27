package cc.fascinated.prism.analytics.query.dto.activity;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One actor of a playtime ranking. The name is the actor's {@code player_name} trait from its newest retained snapshot, and is
 * left out when that snapshot has none.
 *
 * @param actorId     the actor's id within its kind
 * @param name        the actor's name from its newest retained snapshot, or {@code null}
 * @param sessions    the sessions the actor started in the window, left-censored ones excluded
 * @param connectedMs the milliseconds the actor was connected across those sessions
 * @param activeMs    the milliseconds the actor was active, or {@code null} when none of its sessions comes from a stream that
 *                    reports backend activity
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PlaytimeRankingRow(
	@JsonProperty("actor_id") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String actorId,
	@OptionalProperty @JsonProperty("name") String name,
	@JsonProperty("sessions") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long sessions,
	@JsonProperty("connected_ms") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long connectedMs,
	@OptionalProperty @JsonProperty("active_ms") Long activeMs) {
}
