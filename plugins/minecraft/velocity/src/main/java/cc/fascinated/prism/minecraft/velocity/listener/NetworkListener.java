package cc.fascinated.prism.minecraft.velocity.listener;

import cc.fascinated.prism.minecraft.command.PrismCommands;
import cc.fascinated.prism.minecraft.entry.PlatformDetector;
import cc.fascinated.prism.minecraft.entry.ProxyLinkMessage;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.proxy.ProxySessions;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import java.net.InetSocketAddress;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.TranslatableComponent;

/**
 * Translates Velocity's player events into the shared proxy session tracking.
 */
public final class NetworkListener {

	public static final MinecraftChannelIdentifier LINK_CHANNEL = MinecraftChannelIdentifier.from(ProxyLinkMessage.CHANNEL);

	private final PluginRuntime<?> runtime;
	private final ProxySessions<Player> sessions;

	public NetworkListener(PluginRuntime<?> runtime, BooleanSupplier shuttingDown, PlatformDetector platformDetector) {
		this.runtime = runtime;
		this.sessions = new ProxySessions<>(runtime, shuttingDown, platformDetector);
	}

	@Subscribe
	public void onPostLogin(PostLoginEvent event) {
		Player player = event.getPlayer();
		sessions.onLogin(player, player.getUniqueId(), player.getUsername(),
			player.getVirtualHost().map(InetSocketAddress::getHostString).orElse(null), player::getRemoteAddress,
			protocolVersion(player));
		runtime.notifyAdminJoin(player.hasPermission(PrismCommands.ADMIN_PERMISSION), player::sendMessage);
	}

	/**
	 * Reads the player's protocol number from the connection. An unknown version stays absent rather than becoming a
	 * placeholder number.
	 *
	 * @param player the logged-in player
	 * @return the protocol number, or empty when Velocity does not know the version
	 */
	private static OptionalInt protocolVersion(Player player) {
		ProtocolVersion version = player.getProtocolVersion();
		return version.isUnknown() ? OptionalInt.empty() : OptionalInt.of(version.getProtocol());
	}

	/**
	 * Uses the last confirmed backend for switches. Velocity may clear its previous server when a kick redirects a
	 * player, but their proxy connection and network session stay open.
	 *
	 * @param event the completed backend connection
	 */
	@Subscribe
	public void onServerPostConnect(ServerPostConnectEvent event) {
		Player player = event.getPlayer();
		ServerConnection current = player.getCurrentServer().orElse(null);
		if (current == null) {
			return;
		}
		String backend = current.getServerInfo().getName();
		if (!ProxyLinkMessage.validBackendName(backend)) {
			return;
		}
		sessions.linkMessage(backend).ifPresent((message) -> current.sendPluginMessage(LINK_CHANNEL, message));
		sessions.onBackendConnected(player, backend, event.getPreviousServer() == null, player.getClientBrand());
	}

	@Subscribe(priority = Short.MIN_VALUE)
	public void onKick(KickedFromServerEvent event) {
		String translationKey = event.getServerKickReason().orElse(null) instanceof TranslatableComponent reason ? reason.key() : null;
		sessions.onKick(event.getPlayer(), event.getResult() instanceof KickedFromServerEvent.DisconnectPlayer, translationKey);
	}

	@Subscribe
	public void onDisconnect(DisconnectEvent event) {
		sessions.onDisconnect(event.getPlayer(), event.getLoginStatus() == DisconnectEvent.LoginStatus.CONFLICTING_LOGIN);
	}

	@Subscribe(priority = Short.MAX_VALUE)
	public void onPluginMessage(PluginMessageEvent event) {
		if (LINK_CHANNEL.equals(event.getIdentifier()) && event.getSource() instanceof Player) {
			event.setResult(PluginMessageEvent.ForwardResult.handled());
		}
	}

	public int onlineCount() {
		return sessions.onlineCount();
	}
}
