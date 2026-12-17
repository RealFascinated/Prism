package cc.fascinated.prism.analytics.game.minecraft.domain.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Adds a host to the join domain list.
 *
 * @param host the host to list, such as {@code play.example.com}
 * @param displayName the label shown instead of the host, or empty to show the host
 * @param notes free text about the host, or empty
 */
public record MinecraftDomainRequest(
	@Schema(example = "play.example.com") @NotBlank @Size(max = 253) String host,
	@OptionalProperty @JsonProperty("display_name") @Size(max = 64) String displayName,
	@OptionalProperty @Size(max = 2000) String notes) {
}
