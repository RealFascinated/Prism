package cc.fascinated.prism.minecraft.lifecycle;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds the complete trait snapshot a plugin sends for a player. A snapshot replaces the whole profile, so every
 * snapshot carries the player's name alongside whatever other traits the reporter knows.
 */
final class TraitSnapshots {

	private static final String PLAYER_NAME_KEY = "player_name";

	/**
	 * Adds the player's name to a set of traits without modifying the caller's map.
	 *
	 * @param playerName the name exactly as the platform reports it
	 * @param traits the traits the reporter knows, or none
	 * @return the complete snapshot
	 */
	static Map<String, Object> withPlayerName(String playerName, Map<String, Object> traits) {
		Map<String, Object> snapshot = new LinkedHashMap<>(traits);
		snapshot.put(PLAYER_NAME_KEY, playerName);
		return snapshot;
	}
}
