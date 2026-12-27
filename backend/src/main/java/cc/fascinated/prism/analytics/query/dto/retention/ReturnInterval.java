package cc.fascinated.prism.analytics.query.dto.retention;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * The average gap between an actor's active days, for actors that have a gap.
 *
 * @param status                  {@code ok}, {@code building} or {@code partial}, as on {@link CohortMatrix}
 * @param averageReturnIntervalMs mean gap in milliseconds between consecutive distinct active UTC days, each actor's
 *                                mean weighted equally across the returning actors; null when none returned
 * @param returningActors         actors of the window with at least one gap
 */
public record ReturnInterval(
	@JsonProperty("status") @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"ok", "building", "partial"}) String status,
	@OptionalProperty @JsonProperty("average_return_interval_ms") @Schema(description = "Milliseconds. Null when no actor returned.") Double averageReturnIntervalMs,
	@JsonProperty("returning_actors") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long returningActors) {
}
