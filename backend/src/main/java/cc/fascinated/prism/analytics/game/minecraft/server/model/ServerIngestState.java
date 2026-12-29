package cc.fascinated.prism.analytics.game.minecraft.server.model;

import java.util.UUID;

/**
 * What decides whether a server may receive data, read without loading the server's entity.
 *
 * @param id the server ID
 * @param deletionState whether the server is being or has been erased
 * @param archived whether the server is archived, so its history may not grow
 */
public record ServerIngestState(UUID id, MinecraftServerDeletionState deletionState, boolean archived) {

	public boolean isActive() {
		return deletionState == MinecraftServerDeletionState.ACTIVE && !archived;
	}
}
