package cc.fascinated.prism.minecraft.paper.entry;

import com.viaversion.viaversion.api.Via;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Reads a player's protocol number through the ViaVersion API. It is kept apart from {@link PaperProtocolVersion} so the
 * JVM only links ViaVersion classes once ViaVersion is enabled, and a server without it never loads them.
 */
final class ViaVersionProtocol {

	/**
	 * Reads the protocol number ViaVersion negotiated for a connected player.
	 *
	 * @param playerId the player's unique id
	 * @return the protocol number, or empty when ViaVersion reports no connection for the player
	 */
	static OptionalInt read(UUID playerId) {
		int protocolVersion = Via.getAPI().getPlayerVersion(playerId);
		return protocolVersion > 0 ? OptionalInt.of(protocolVersion) : OptionalInt.empty();
	}
}
