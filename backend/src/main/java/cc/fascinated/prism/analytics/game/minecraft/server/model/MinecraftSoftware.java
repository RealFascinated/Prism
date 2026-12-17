package cc.fascinated.prism.analytics.game.minecraft.server.model;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The server software a registration may declare. A proxy routes players between backends; a backend is a game server
 * the proxy can link to.
 */
public enum MinecraftSoftware {

	PAPER(false),
	FOLIA(false),
	VELOCITY(true),
	BUNGEECORD(true);

	private final boolean proxy;

	MinecraftSoftware(boolean proxy) {
		this.proxy = proxy;
	}

	/**
	 * Whether this software is a proxy.
	 *
	 * @return {@code true} for a proxy, {@code false} for a backend
	 */
	public boolean isProxy() {
		return proxy;
	}

	/**
	 * The lowercase name the plugin sends and the database stores.
	 *
	 * @return the wire name
	 */
	public String wireName() {
		return name().toLowerCase(Locale.ROOT);
	}

	/**
	 * Finds the software a registration names.
	 *
	 * @param wireName the value the plugin sent
	 * @return the software, empty when the name is not one this game supports
	 */
	public static Optional<MinecraftSoftware> fromWireName(String wireName) {
		return Arrays.stream(values()).filter((software) -> software.wireName().equals(wireName)).findFirst();
	}

	/**
	 * The wire names of the proxy software, used to tell a proxy row from a backend row in SQL.
	 *
	 * @return the lowercase names of every proxy
	 */
	public static List<String> proxyWireNames() {
		return Arrays.stream(values()).filter(MinecraftSoftware::isProxy).map(MinecraftSoftware::wireName).toList();
	}
}
