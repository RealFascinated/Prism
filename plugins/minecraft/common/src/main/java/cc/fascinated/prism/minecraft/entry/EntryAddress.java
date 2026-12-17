package cc.fascinated.prism.minecraft.entry;

import cc.fascinated.prism.client.ClientIp;
import java.net.InetSocketAddress;

public final class EntryAddress {

	/**
	 * Extracts the numeric peer address without DNS. The country lookup does not accept an IPv6 zone.
	 *
	 * @param address the player's own connection address
	 * @return the numeric address, or null when the peer address is missing or unresolved
	 */
	public static ClientIp numericPeer(InetSocketAddress address) {
		if (address == null || address.getAddress() == null) {
			return null;
		}
		String literal = address.getAddress().getHostAddress();
		int zoneStart = literal.indexOf('%');
		return new ClientIp(zoneStart < 0 ? literal : literal.substring(0, zoneStart));
	}
}
