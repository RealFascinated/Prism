package cc.fascinated.prism.analytics.game.minecraft.server.model;

/**
 * Where a server is in its deletion. Anything but {@link #ACTIVE} is a tombstone: ingest and registration refuse the ID.
 */
public enum MinecraftServerDeletionState {

	ACTIVE,
	DELETING,
	DELETED
}
