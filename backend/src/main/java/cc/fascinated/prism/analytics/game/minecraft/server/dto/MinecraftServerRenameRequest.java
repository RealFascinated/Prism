package cc.fascinated.prism.analytics.game.minecraft.server.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record MinecraftServerRenameRequest(@NotBlank @Size(max = 64) String name,
	@JsonProperty("expected_revision") @NotNull @Min(1) Long expectedRevision) {
}
