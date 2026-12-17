package cc.fascinated.prism.analytics.game.minecraft.domain.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Changes a domain's host, display name and notes.
 *
 * @param host the host the domain lists, such as {@code play.example.com}
 * @param expectedRevision the revision the domain had when it was read
 * @param displayName the label shown instead of the host, or empty to show the host
 * @param notes free text about the host, or empty
 */
public record MinecraftDomainUpdateRequest(
	@Schema(example = "play.example.com") @NotBlank @Size(max = 253) String host,
	@JsonProperty("expected_revision") @NotNull @Min(1) Long expectedRevision,
	@OptionalProperty @JsonProperty("display_name") @Size(max = 64) String displayName,
	@OptionalProperty @Size(max = 2000) String notes) {
}
