package cc.fascinated.prism.analytics.game.minecraft.domain.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Changes a domain label's display name and notes. The host is the label's key and cannot change.
 *
 * @param expectedRevision the revision the label had when it was read
 * @param displayName the label shown instead of the host, or empty to show the host
 * @param notes free text about the host, or empty
 */
public record MinecraftDomainUpdateRequest(
	@JsonProperty("expected_revision") @NotNull @Min(1) Long expectedRevision,
	@JsonProperty("display_name") @Size(max = 64) String displayName,
	@Size(max = 2000) String notes) {
}
