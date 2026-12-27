package cc.fascinated.prism.minecraft.bungee.listener;

import cc.fascinated.prism.minecraft.bungee.BungeeChat;
import cc.fascinated.prism.minecraft.command.PrismCommands;
import cc.fascinated.prism.minecraft.entry.PlatformDetector;
import cc.fascinated.prism.minecraft.entry.ProxyLinkMessage;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.proxy.ProxySessions;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.md_5.bungee.api.chat.TranslatableComponent;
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

	private static final String BRAND_CHANNEL = "minecraft:brand";
	private static final String LEGACY_BRAND_CHANNEL = "MC|Brand";

	private final PluginRuntime<?> runtime;
	private final ProxySessions<ProxiedPlayer> sessions;
	private final Consumer<Runnable> brandTimeout;

	/**
	 * Creates the listener.
	 *
	 * @param runtime receives the entries, switches and quits
	 * @param shuttingDown whether the proxy is stopping
	 * @param platformDetector classifies each entering player as Java or Bedrock
	 * @param brandTimeout runs a task once, after the time a client gets to send its brand
	 */
	public NetworkListener(PluginRuntime<?> runtime, BooleanSupplier shuttingDown, PlatformDetector platformDetector,
		Consumer<Runnable> brandTimeout) {
		this.runtime = runtime;
		this.brandTimeout = brandTimeout;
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
			(message) -> BungeeChat.send(player, message));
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
	 * It usually fires before the client has sent its brand, so that entry waits for the brand.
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
		if (event.getFrom() == null && player.getClientBrand() == null) {
			sessions.onEntryBeforeBrand(player, backend);
			brandTimeout.accept(() -> sessions.onClientBrand(player, player.getClientBrand()));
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
		String translationKey = event.getReason() instanceof TranslatableComponent reason ? reason.getTranslate() : null;
		sessions.onKick(event.getPlayer(), !redirected, translationKey);
	}

	@EventHandler
	public void onPlayerDisconnect(PlayerDisconnectEvent event) {
		sessions.onDisconnect(event.getPlayer(), false);
	}

	/**
	 * Reports a held entry once the player's brand message arrives. It also keeps the link channel to the proxy, as
	 * Velocity does: a player's own message on it is never passed to a backend. The brand is read from the message
	 * because BungeeCord stores it on the player only after this event.
	 *
	 * @param event a plugin message passing through the proxy
	 */
	@EventHandler
	public void onPluginMessage(PluginMessageEvent event) {
		if (!(event.getSender() instanceof ProxiedPlayer player)) {
			return;
		}
		if (ProxyLinkMessage.CHANNEL.equals(event.getTag())) {
			event.setCancelled(true);
		} else if (BRAND_CHANNEL.equals(event.getTag()) || LEGACY_BRAND_CHANNEL.equals(event.getTag())) {
			sessions.onClientBrand(player, brandOf(event.getData()));
		}
	}

	/**
	 * Skips the VarInt length that precedes the brand in its message.
	 */
	private static String brandOf(byte[] data) {
		int start = 0;
		while (start < data.length && (data[start] & 0x80) != 0) {
			start++;
		}
		start = Math.min(start + 1, data.length);
		return new String(data, start, data.length - start, StandardCharsets.UTF_8);
	}

	public int onlineCount() {
		return sessions.onlineCount();
	}
}
