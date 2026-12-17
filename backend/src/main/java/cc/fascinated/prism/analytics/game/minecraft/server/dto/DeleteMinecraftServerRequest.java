package cc.fascinated.prism.analytics.game.minecraft.server.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Asks for a server's events and metrics to be deleted. Both values prove the caller read the server as it is now.
 *
 * @param name the server's current name, exactly as shown
 * @param expectedRevision the revision the server had when it was read
 */
public record DeleteMinecraftServerRequest(@NotBlank String name,
	@JsonProperty("expected_revision") @NotNull @Min(1) Long expectedRevision) {
}
