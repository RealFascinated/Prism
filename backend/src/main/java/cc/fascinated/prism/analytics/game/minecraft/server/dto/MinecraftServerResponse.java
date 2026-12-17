package cc.fascinated.prism.analytics.game.minecraft.server.dto;

import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerRow;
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
 */
public record MinecraftServerResponse(
	UUID id,
	String name,
	String software,
	@JsonProperty("plugin_version") String pluginVersion,
	@JsonProperty("game_version") String gameVersion,
	@JsonProperty("first_seen") Instant firstSeen,
	@JsonProperty("last_seen") Instant lastSeen,
	@JsonProperty("archived_at") Instant archivedAt,
	long revision) {

	/**
	 * Maps a stored server to its response.
	 *
	 * @param row the server
	 * @return the response
	 */
	public static MinecraftServerResponse of(MinecraftServerRow row) {
		return new MinecraftServerResponse(row.getId().id(), row.getName(), row.getSoftware(), row.getPluginVersion(),
			row.getGameVersion(), row.getFirstSeen(), row.getLastSeen(), row.getArchivedAt(), row.getRevision());
	}
}
