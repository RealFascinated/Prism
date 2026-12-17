package cc.fascinated.prism.analytics.game.minecraft.vote.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Changes a vote site's label, reporter and enabled flag. The site name stays as it was created.
 *
 * @param expectedRevision the revision the site had when it was read
 * @param name the label shown for the site
 * @param reporterId the server whose vote plugin forwards the site's votes
 * @param enabled whether the site's votes are accepted
 */
public record MinecraftVoteSiteUpdateRequest(
	@JsonProperty("expected_revision") @NotNull @Min(1) Long expectedRevision,
	@NotBlank @Size(max = 64) String name,
	@JsonProperty("reporter_id") @NotNull UUID reporterId,
	@NotNull Boolean enabled) {
}
