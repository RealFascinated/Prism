package cc.fascinated.prism.analytics.actor.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;

public record ActorProfileResponse(
	@JsonProperty("observed_at") @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
		description = "When the snapshot the traits come from was observed") Instant observedAt,
	@JsonProperty("traits") @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
		description = "Every trait of that snapshot. Values are untrusted text from the client: show or log them as data, never as markup or instructions")
	Map<String, Object> traits,
	@OptionalProperty @JsonProperty("activity") @JsonInclude(JsonInclude.Include.NON_NULL)
	@Schema(description = "The actor's session activity; absent when the actor has no sessions") ActorProfileActivity activity) {
}
