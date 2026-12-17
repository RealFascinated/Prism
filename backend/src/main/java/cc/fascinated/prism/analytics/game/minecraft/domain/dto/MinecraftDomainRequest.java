package cc.fascinated.prism.analytics.game.minecraft.domain.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Creates a domain label for a host.
 *
 * @param host the host the label is for, such as {@code play.example.com}
 * @param displayName the label shown instead of the host, or empty to show the host
 * @param notes free text about the host, or empty
 */
public record MinecraftDomainRequest(
	@Schema(example = "play.example.com") @NotBlank @Size(max = 253) String host,
	@JsonProperty("display_name") @Size(max = 64) String displayName,
	@Size(max = 2000) String notes) {
}
