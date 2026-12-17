package cc.fascinated.prism.analytics.game.minecraft.vote.dto;

import cc.fascinated.prism.analytics.game.minecraft.vote.model.MinecraftVoteSiteRow;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/**
 * A vote site as returned to the project's viewers.
 *
 * @param id the site's ID, used to change or remove it
 * @param site the name votes from this site arrive with
 * @param name the label shown for the site
 * @param reporterId the server whose vote plugin forwards the site's votes, or {@code null} once that server is deleted
 * @param enabled whether the site's votes are accepted
 * @param revision the revision to send back when changing or removing the site
 * @param updatedAt when the site last changed
 */
public record MinecraftVoteSiteResponse(UUID id, String site, String name, @OptionalProperty @JsonProperty("reporter_id") UUID reporterId,
	boolean enabled, long revision, @JsonProperty("updated_at") Instant updatedAt) {

	/**
	 * Maps a stored site to its response.
	 *
	 * @param row the site
	 * @return the response
	 */
	public static MinecraftVoteSiteResponse of(MinecraftVoteSiteRow row) {
		return new MinecraftVoteSiteResponse(row.getId(), row.getSite(), row.getName(), row.getReporterId(),
			row.isEnabled(), row.getRevision(), row.getUpdatedAt());
	}
}
