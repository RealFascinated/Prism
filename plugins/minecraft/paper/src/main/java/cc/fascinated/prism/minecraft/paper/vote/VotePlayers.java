package cc.fascinated.prism.minecraft.paper.vote;

import java.util.Optional;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * Finds a player's UUID from the exact name a vote carries. An online player wins; otherwise only a player the server
 * already has cached is matched. Names are compared exactly, so a name that differs only by letter case is not matched,
 * and no network lookup is made.
 */
public final class VotePlayers {

	/**
	 * Resolves a voting player's name on the server thread.
	 *
	 * @param username the name exactly as the vote carries it
	 * @return the player's UUID, or empty when no online or cached player has exactly that name
	 */
	public static Optional<UUID> resolve(String username) {
		Player online = Bukkit.getPlayerExact(username);
		if (online != null && username.equals(online.getName())) {
			return Optional.of(online.getUniqueId());
		}
		OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(username);
		if (cached != null && username.equals(cached.getName())) {
			return Optional.of(cached.getUniqueId());
		}
		return Optional.empty();
	}
}
