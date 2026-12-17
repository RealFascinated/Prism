package cc.fascinated.prism.analytics.game.minecraft.server.dto;

import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionStage;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionState;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerRow;
import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/**
 * A registered server.
 *
 * @param id the stable server UUIDv7 the plugin reports on every event and metric
 * @param name the name shown on pages
 * @param software the server software
 * @param pluginVersion the Prism plugin version last registered
 * @param gameVersion the game version last registered, or {@code null} for a proxy that did not send one
 * @param firstSeen when the server first registered; never changes
 * @param lastSeen when the server last registered
 * @param archivedAt when the server was archived, or {@code null} while it is active
 * @param revision the revision a change must quote
 * @param proxyId the ID of the proxy this backend is linked to, or {@code null} when it is not linked
 * @param proxyBackend the name the proxy uses for this backend, or {@code null} when it is not linked
 * @param deletionState whether the server's data is being deleted or has been, {@code ACTIVE} otherwise
 * @param deletionStage the stage of a deletion in progress, or {@code null} when none started
 * @param completedUnits the units of the current stage that are done
 * @param totalUnits the units of the current stage
 * @param lastErrorCode the code of the error that stopped the deletion, or {@code null} while it runs cleanly
 * @param deletedAt when the deletion completed, or {@code null} before
 */
public record MinecraftServerResponse(
	UUID id,
	String name,
	String software,
	@JsonProperty("plugin_version") String pluginVersion,
	@OptionalProperty @JsonProperty("game_version") String gameVersion,
	@JsonProperty("first_seen") Instant firstSeen,
	@JsonProperty("last_seen") Instant lastSeen,
	@OptionalProperty @JsonProperty("archived_at") Instant archivedAt,
	long revision,
	@OptionalProperty @JsonProperty("proxy_id") UUID proxyId,
	@OptionalProperty @JsonProperty("proxy_backend") String proxyBackend,
	@JsonProperty("deletion_state") MinecraftServerDeletionState deletionState,
	@OptionalProperty @JsonProperty("deletion_stage") MinecraftServerDeletionStage deletionStage,
	@JsonProperty("completed_units") int completedUnits,
	@JsonProperty("total_units") int totalUnits,
	@OptionalProperty @JsonProperty("last_error_code") String lastErrorCode,
	@OptionalProperty @JsonProperty("deleted_at") Instant deletedAt) {

	/**
	 * Maps a stored server to its response.
	 *
	 * @param row the server
	 * @return the response
	 */
	public static MinecraftServerResponse of(MinecraftServerRow row) {
		return new MinecraftServerResponse(row.getId().id(), row.getName(), row.getSoftware(), row.getPluginVersion(),
			row.getGameVersion(), row.getFirstSeen(), row.getLastSeen(), row.getArchivedAt(), row.getRevision(),
			row.getProxyId(), row.getProxyBackend(), row.getDeletionState(), row.getDeletionStage(),
			row.getCompletedUnits(), row.getTotalUnits(), row.getLastErrorCode(), row.getDeletedAt());
	}
}
