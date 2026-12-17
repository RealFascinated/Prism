package cc.fascinated.prism.analytics.actor.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/**
 * The activity of one actor across its retained sessions. Figures the snapshot cannot yet answer are null, never zero.
 *
 * @param status      how the figures were read
 * @param firstSeen   the start of the actor's earliest session, or null while building
 * @param lastSeen    the end of the actor's latest session, or null while building
 * @param sessions    how many sessions started in the retained history, or null while building
 * @param connectedMs the milliseconds the actor was connected across those sessions, or null while building
 * @param activeMs    the milliseconds the actor was active, or null when no session reports activity or while building
 */
public record ActorProfileActivity(
	@JsonProperty("status") @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
		allowableValues = {"ok", "building", "partial"},
		description = "ok when the figures are read; building or partial when the kind's history cannot answer yet") String status,
	@OptionalProperty @JsonProperty("first_seen") @Schema(description = "When the actor's first session started") Instant firstSeen,
	@OptionalProperty @JsonProperty("last_seen") @Schema(description = "When the actor's last session ended") Instant lastSeen,
	@OptionalProperty @JsonProperty("sessions") @Schema(description = "Sessions the actor started in the retained history") Long sessions,
	@OptionalProperty @JsonProperty("connected_ms") @Schema(description = "Milliseconds connected across the sessions") Long connectedMs,
	@OptionalProperty @JsonProperty("active_ms") @Schema(description = "Milliseconds active across the sessions, null when no session reports activity") Long activeMs) {
}
