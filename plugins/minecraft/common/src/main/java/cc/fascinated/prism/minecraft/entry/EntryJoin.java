package cc.fascinated.prism.minecraft.entry;

import cc.fascinated.prism.client.ClientIp;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * One player's accepted connection at the edge that reports the entry: a direct Paper join or a proxy's first backend
 * connect.
 *
 * @param connectionId identifies the accepted connection, so it is reported once
 * @param playerUuid the player's authenticated UUID, which is the actor's identifier
 * @param playerName the name as the platform reports it, with its case and prefixes kept
 * @param layer which edge reports the entry
 * @param rejoinGraceMillis the rejoin grace frozen when the connection started
 * @param toServer the backend the proxy routed the player to, or null for a direct join
 * @param host the virtual host the player used, not yet normalized, or null when unavailable
 * @param platform {@code java} or {@code bedrock} when the entry owner knows it, or null
 * @param clientAddress the player's address for the country lookup, or null
 * @param protocolVersion the protocol number the player connected with, or empty when the platform cannot supply it
 * @param clientBrand the normalized client brand from {@link ClientBrand#normalize}, or null when unknown
 */
public record EntryJoin(
	UUID connectionId,
	UUID playerUuid,
	String playerName,
	Layer layer,
	long rejoinGraceMillis,
	String toServer,
	String host,
	String platform,
	ClientIp clientAddress,
	OptionalInt protocolVersion,
	String clientBrand
) {

	/** Which edge reports the entry. */
	public enum Layer {
		DIRECT,
		PROXY
	}
}
