package cc.fascinated.prism.analytics.game.minecraft.server.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * Archives or restores a server.
 *
 * @param expectedRevision the revision the server had when it was read
 */
public record MinecraftServerArchiveRequest(@JsonProperty("expected_revision") @NotNull @Min(1) Long expectedRevision) {
}
