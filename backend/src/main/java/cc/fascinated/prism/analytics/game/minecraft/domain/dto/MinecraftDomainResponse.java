package cc.fascinated.prism.analytics.game.minecraft.domain.dto;

import cc.fascinated.prism.analytics.game.minecraft.domain.model.MinecraftDomainRow;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/**
 * A domain label as returned to the project's viewers.
 *
 * @param id the label's ID, used to change or remove it
 * @param host the host the label is for
 * @param displayName the label shown instead of the host, or {@code null}
 * @param notes free text about the host, or {@code null}
 * @param revision the revision to send back when changing or removing the label
 * @param updatedAt when the label last changed
 */
public record MinecraftDomainResponse(UUID id, String host, @OptionalProperty @JsonProperty("display_name") String displayName, @OptionalProperty String notes,
	long revision, @JsonProperty("updated_at") Instant updatedAt) {

	/**
	 * Maps a stored label to its response.
	 *
	 * @param row the label
	 * @return the response
	 */
	public static MinecraftDomainResponse of(MinecraftDomainRow row) {
		return new MinecraftDomainResponse(row.getId(), row.getHost(), row.getDisplayName(), row.getNotes(),
			row.getRevision(), row.getUpdatedAt());
	}
}
