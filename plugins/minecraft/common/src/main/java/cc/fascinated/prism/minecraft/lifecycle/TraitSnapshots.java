package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.client.lifecycle.ActorLifecycle;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Builds the complete trait snapshot a plugin sends for a player. A snapshot replaces the whole profile, so every
 * snapshot carries the player's identity alongside whatever other traits the reporter knows.
 */
final class TraitSnapshots {

	private static final String LAYER_KEY = "layer";
	private static final String PLAYER_NAME_KEY = "player_name";

	/**
	 * Adds the reporting layer, the player's name and UUID to a set of traits without modifying the caller's map. The
	 * layer and UUID win over any values already in the traits, matching the lifecycle events.
	 *
	 * @param playerName the name exactly as the platform reports it
	 * @param playerUuid the player's UUID, which identifies the actor
	 * @param layer the layer reporting the snapshot, {@code backend} or {@code proxy}
	 * @param traits the traits the reporter knows, or none
	 * @return the complete snapshot
	 */
	static Map<String, Object> withPlayerIdentity(String playerName, UUID playerUuid, String layer,
		Map<String, Object> traits) {
		Map<String, Object> snapshot = new LinkedHashMap<>(traits);
		snapshot.put(LAYER_KEY, layer);
		snapshot.put(PLAYER_NAME_KEY, playerName);
		snapshot.put(ActorLifecycle.PLAYER_UUID_KEY, playerUuid.toString());
		return snapshot;
	}
}
