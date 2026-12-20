package cc.fascinated.prism.analytics.actor.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;

public record PlayerSearchResult(
	@JsonProperty("actor_id") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String actorId,
	@JsonProperty("name") @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name) {
}
