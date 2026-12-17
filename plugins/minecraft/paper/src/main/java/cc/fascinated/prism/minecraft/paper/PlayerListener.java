package cc.fascinated.prism.minecraft.paper;

import cc.fascinated.prism.client.ClientIp;
import cc.fascinated.prism.minecraft.EntryJoin;
import cc.fascinated.prism.minecraft.PluginRuntime;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * Reports a direct player join when this server decided it sends entries, and shows admins any setup notice on join.
 * Joins that arrive through a proxy are reported by the proxy, so this listener sends nothing for them.
 */
final class PlayerListener implements Listener {

	/**
	 * The rejoin grace frozen on each direct {@code network.join}. It is the default of {@code sessions.rejoin-grace}, which
	 * is not configurable yet.
	 */
	private static final long DIRECT_REJOIN_GRACE_MILLIS = Duration.ofMinutes(1).toMillis();

	private final PluginRuntime runtime;
	private final EntryOwnership entryOwnership;
	private final ProxyLink proxyLink;
	private final ServerTasks tasks;

	/**
	 * Creates the listener.
	 *
	 * @param runtime queues entries and shows admin notices
	 * @param entryOwnership supplies whether this server reports entries
	 * @param proxyLink sees each join so the proxy notice timer can start
	 * @param tasks delivers admin notices on the admin's thread
	 */
	PlayerListener(PluginRuntime runtime, EntryOwnership entryOwnership, ProxyLink proxyLink, ServerTasks tasks) {
		this.runtime = runtime;
		this.entryOwnership = entryOwnership;
		this.proxyLink = proxyLink;
		this.tasks = tasks;
	}

	/**
	 * Handles an accepted join: reports the direct entry once, starts the proxy notice timer and shows admins the notice.
	 *
	 * @param event the join
	 */
	@EventHandler
	public void onPlayerJoin(PlayerJoinEvent event) {
		Player player = event.getPlayer();
		proxyLink.onPlayerJoin();
		EntryOwnership.Decision decision = entryOwnership.decision();
		if (decision != null && decision.reportsDirectEntries()) {
			runtime.reportJoin(directEntry(player, decision));
		}
		runtime.notifyAdminJoin(new PaperSender(player, tasks));
	}

	private static EntryJoin directEntry(Player player, EntryOwnership.Decision decision) {
		InetSocketAddress virtualHost = player.getVirtualHost();
		String host = virtualHost == null ? null : virtualHost.getHostString();
		ClientIp clientAddress = decision.countryInput() ? peerAddress(player) : null;
		return new EntryJoin(
			UUID.randomUUID(),
			player.getUniqueId(),
			player.getName(),
			EntryJoin.Layer.DIRECT,
			DIRECT_REJOIN_GRACE_MILLIS,
			null,
			host,
			null,
			clientAddress
		);
	}

	/**
	 * Returns the player's own connection address without its IPv6 zone, which the country lookup does not take.
	 *
	 * @param player the joining player
	 * @return the address, or null when the connection has none
	 */
	private static ClientIp peerAddress(Player player) {
		InetSocketAddress address = player.getAddress();
		if (address == null || address.getAddress() == null) {
			return null;
		}
		String literal = address.getAddress().getHostAddress();
		int zoneStart = literal.indexOf('%');
		return new ClientIp(zoneStart < 0 ? literal : literal.substring(0, zoneStart));
	}
}
