package cc.fascinated.prism.minecraft.bungee.listener;

import cc.fascinated.prism.minecraft.command.PrismCommands;
import cc.fascinated.prism.minecraft.entry.PlatformDetector;
import cc.fascinated.prism.minecraft.entry.ProxyLinkMessage;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.proxy.ProxySessions;
import java.net.InetSocketAddress;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.connection.Server;
import net.md_5.bungee.api.event.PlayerDisconnectEvent;
import net.md_5.bungee.api.event.PluginMessageEvent;
import net.md_5.bungee.api.event.PostLoginEvent;
import net.md_5.bungee.api.event.ServerConnectedEvent;
import net.md_5.bungee.api.event.ServerKickEvent;
import net.md_5.bungee.api.event.ServerSwitchEvent;
import net.md_5.bungee.api.plugin.Listener;
import net.md_5.bungee.event.EventHandler;

/**
 * Translates BungeeCord's player events into the shared proxy session tracking.
 */
public final class NetworkListener implements Listener {

	private final PluginRuntime<?> runtime;
	private final ProxySessions<ProxiedPlayer> sessions;

	public NetworkListener(PluginRuntime<?> runtime, BooleanSupplier shuttingDown, PlatformDetector platformDetector) {
		this.runtime = runtime;
		this.sessions = new ProxySessions<>(runtime, shuttingDown, platformDetector);
	}

	@EventHandler
	public void onPostLogin(PostLoginEvent event) {
		ProxiedPlayer player = event.getPlayer();
		InetSocketAddress virtualHost = player.getPendingConnection().getVirtualHost();
		sessions.onLogin(player, player.getUniqueId(), player.getName(),
			virtualHost == null ? null : virtualHost.getHostString(), player::getAddress,
			OptionalInt.of(player.getPendingConnection().getVersion()));
		runtime.notifyAdminJoin(player.hasPermission(PrismCommands.ADMIN_PERMISSION),
			(message) -> player.sendMessage(PlainTextComponentSerializer.plainText().serialize(message)));
	}

	/**
	 * Sends the backend its link message as soon as the player reaches it. The link is sent on every connect, as on
	 * Velocity, so a backend that restarts while connected still learns its proxy.
	 *
	 * @param event the completed backend connection
	 */
	@EventHandler
	public void onServerConnected(ServerConnectedEvent event) {
		String backend = event.getServer().getInfo().getName();
		if (!ProxyLinkMessage.validBackendName(backend)) {
			return;
		}
		sessions.linkMessage(backend).ifPresent((message) -> event.getServer().sendData(ProxyLinkMessage.CHANNEL, message));
	}

	/**
	 * BungeeCord fires this for a first connect and for every switch. A switch without a previous backend is the entry.
	 *
	 * @param event the player's new backend
	 */
	@EventHandler
	public void onServerSwitch(ServerSwitchEvent event) {
		ProxiedPlayer player = event.getPlayer();
		Server current = player.getServer();
		if (current == null) {
			return;
		}
		String backend = current.getInfo().getName();
		if (!ProxyLinkMessage.validBackendName(backend)) {
			return;
		}
		sessions.onBackendConnected(player, backend, event.getFrom() == null, player.getClientBrand());
	}

	/**
	 * A kick ends the player's connection unless BungeeCord redirects them to another backend, which keeps the session.
	 *
	 * @param event the backend's kick of the player
	 */
	@EventHandler
	public void onServerKick(ServerKickEvent event) {
		boolean redirected = event.isCancelled() && event.getCancelServer() != null;
		sessions.onKick(event.getPlayer(), !redirected);
	}

	@EventHandler
	public void onPlayerDisconnect(PlayerDisconnectEvent event) {
		sessions.onDisconnect(event.getPlayer(), false);
	}

	/**
	 * Keeps the link channel to the proxy, as Velocity does: a player's own message on it is never passed to a backend.
	 *
	 * @param event the plugin message on the link channel
	 */
	@EventHandler
	public void onPluginMessage(PluginMessageEvent event) {
		if (ProxyLinkMessage.CHANNEL.equals(event.getTag()) && event.getSender() instanceof ProxiedPlayer) {
			event.setCancelled(true);
		}
	}

	public int onlineCount() {
		return sessions.onlineCount();
	}
}
