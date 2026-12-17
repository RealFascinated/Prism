package cc.fascinated.prism.minecraft.paper.entry;

import java.util.OptionalInt;
import java.util.UUID;
import org.bukkit.Bukkit;

/**
 * Finds a Paper player's protocol number. Paper's API exposes no protocol number, so it comes from ViaVersion when that
 * plugin is installed. Without it the value stays absent rather than guessing the server's own protocol.
 */
public final class PaperProtocolVersion {

	/**
	 * Returns the player's protocol number when ViaVersion is enabled and knows the player.
	 *
	 * @param playerId the player's unique id
	 * @return the protocol number, or empty when ViaVersion is missing or does not know the player
	 */
	public static OptionalInt of(UUID playerId) {
		if (!Bukkit.getPluginManager().isPluginEnabled("ViaVersion")) {
			return OptionalInt.empty();
		}
		return ViaVersionProtocol.read(playerId);
	}
}
