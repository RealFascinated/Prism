package cc.fascinated.prism.analytics.game.minecraft.vote.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Adds a vote site to the project.
 *
 * @param site the name votes from this site arrive with; it cannot be changed later
 * @param name the label shown for the site
 * @param reporterId the server whose vote plugin forwards the site's votes
 * @param enabled whether the site's votes are accepted
 */
public record MinecraftVoteSiteRequest(
	@Schema(example = "example-vote-list") @NotBlank @Size(max = 64) String site,
	@NotBlank @Size(max = 64) String name,
	@JsonProperty("reporter_id") @NotNull UUID reporterId,
	@NotNull Boolean enabled) {
}
