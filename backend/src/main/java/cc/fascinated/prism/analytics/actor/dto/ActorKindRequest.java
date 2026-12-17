package cc.fascinated.prism.analytics.actor.dto;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.common.config.OptionalProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import tools.jackson.databind.JsonNode;

public record ActorKindRequest(
	@Schema(description = "The revision you loaded; 0 enables the kind")
	@NotNull(message = "Expected revision is required")
	@PositiveOrZero(message = "Expected revision cannot be negative")
	Long expectedRevision,
	@OptionalProperty @Schema(description = "A preset the project type offers. Send this or rules, not both")
	String preset,
	@OptionalProperty @Schema(implementation = ActorRules.class, description = "Complete rules for the kind. Send this or preset, not both")
	JsonNode rules) {
}
