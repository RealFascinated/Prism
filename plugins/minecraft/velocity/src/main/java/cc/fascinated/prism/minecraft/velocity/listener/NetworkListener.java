package cc.fascinated.prism.minecraft.velocity.listener;

import cc.fascinated.prism.client.ClientIp;
import cc.fascinated.prism.minecraft.command.PrismCommands;
import cc.fascinated.prism.minecraft.config.PluginSessions;
import cc.fascinated.prism.minecraft.entry.EntryAddress;
import cc.fascinated.prism.minecraft.entry.EntryHostNormalizer;
import cc.fascinated.prism.minecraft.entry.EntryJoin;
import cc.fascinated.prism.minecraft.entry.PlatformDetector;
import cc.fascinated.prism.minecraft.entry.ProxyLinkMessage;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import java.net.InetSocketAddress;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

public final class NetworkListener {

	public static final MinecraftChannelIdentifier LINK_CHANNEL = MinecraftChannelIdentifier.from(ProxyLinkMessage.CHANNEL);

	private final PluginRuntime runtime;
	private final BooleanSupplier shuttingDown;
	private final PlatformDetector platformDetector;
	private final Map<Player, Connection> connections = new IdentityHashMap<>();
	private volatile int onlineCount;

	public NetworkListener(PluginRuntime runtime, BooleanSupplier shuttingDown, PlatformDetector platformDetector) {
		this.runtime = runtime;
		this.shuttingDown = shuttingDown;
		this.platformDetector = platformDetector;
	}

	@Subscribe
	public synchronized void onPostLogin(PostLoginEvent event) {
		Player player = event.getPlayer();
		String host = EntryHostNormalizer.normalize(player.getVirtualHost().map(InetSocketAddress::getHostString).orElse(null));
		ClientIp address = runtime.geoEnabled() ? EntryAddress.numericPeer(player.getRemoteAddress()) : null;
		connections.putIfAbsent(player, new Connection(player.getUniqueId(), player.getUsername(), host, address));
		runtime.notifyAdminJoin(player.hasPermission(PrismCommands.ADMIN_PERMISSION), player::sendMessage);
	}

	/**
	 * Uses the last confirmed backend for switches. Velocity may clear its previous server when a kick redirects a
	 * player, but their proxy connection and network session stay open.
	 *
	 * @param event the completed backend connection
	 */
	@Subscribe
	public synchronized void onServerPostConnect(ServerPostConnectEvent event) {
		Player player = event.getPlayer();
		ServerConnection current = player.getCurrentServer().orElse(null);
		if (current == null) {
			return;
		}
		String backend = current.getServerInfo().getName();
		if (!ProxyLinkMessage.validBackendName(backend)) {
			return;
		}
		UUID proxyId = runtime.serverId();
		if (proxyId != null) {
			current.sendPluginMessage(LINK_CHANNEL, new ProxyLinkMessage(proxyId, backend).encode());
		}
		Connection connection = connections.get(player);
		if (connection == null) {
			return;
		}
		if (connection.backend == null) {
			if (event.getPreviousServer() == null) {
				connection.backend = backend;
				onlineCount++;
				reportEntry(connection, backend);
			}
			return;
		}
		if (!connection.backend.equals(backend)) {
			runtime.reportProxySwitch(connection.playerUuid, connection.id, connection.playerName, connection.backend, backend);
			connection.backend = backend;
		}
	}

	@Subscribe(priority = Short.MIN_VALUE)
	public synchronized void onKick(KickedFromServerEvent event) {
		Connection connection = connections.get(event.getPlayer());
		if (connection != null && event.getResult() instanceof KickedFromServerEvent.DisconnectPlayer) {
			connection.kicked = true;
		}
	}

	@Subscribe
	public synchronized void onDisconnect(DisconnectEvent event) {
		Connection connection = connections.remove(event.getPlayer());
		if (connection == null || connection.backend == null) {
			return;
		}
		onlineCount--;
		runtime.reportProxyQuit(connection.playerUuid, connection.id, quitReason(event, connection));
	}

	@Subscribe(priority = Short.MAX_VALUE)
	public void onPluginMessage(PluginMessageEvent event) {
		if (LINK_CHANNEL.equals(event.getIdentifier()) && event.getSource() instanceof Player) {
			event.setResult(PluginMessageEvent.ForwardResult.handled());
		}
	}

	public int onlineCount() {
		return onlineCount;
	}

	private void reportEntry(Connection connection, String backend) {
		PluginSessions sessions = runtime.sessions();
		if (sessions != null) {
			runtime.reportProxyJoin(new EntryJoin(connection.id, connection.playerUuid, connection.playerName,
				EntryJoin.Layer.PROXY, sessions.rejoinGrace().toMillis(), backend, connection.host,
				platformDetector.detect(connection.playerUuid), connection.address));
		}
		connection.host = null;
		connection.address = null;
	}

	private String quitReason(DisconnectEvent event, Connection connection) {
		if (shuttingDown.getAsBoolean()) {
			return "proxy_shutdown";
		}
		if (event.getLoginStatus() == DisconnectEvent.LoginStatus.CONFLICTING_LOGIN) {
			return "conflicting_login";
		}
		return connection.kicked ? "kicked" : "disconnected";
	}

	private static final class Connection {

		private final UUID id = UUID.randomUUID();
		private final UUID playerUuid;
		private final String playerName;
		private String host;
		private ClientIp address;
		private String backend;
		private boolean kicked;

		private Connection(UUID playerUuid, String playerName, String host, ClientIp address) {
			this.playerUuid = playerUuid;
			this.playerName = playerName;
			this.host = host;
			this.address = address;
		}
	}
}
