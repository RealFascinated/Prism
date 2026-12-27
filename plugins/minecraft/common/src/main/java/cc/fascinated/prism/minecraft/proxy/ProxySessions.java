package cc.fascinated.prism.minecraft.proxy;

import cc.fascinated.prism.client.ClientIp;
import cc.fascinated.prism.minecraft.config.ConfigRoot;
import cc.fascinated.prism.minecraft.entry.ClientBrand;
import cc.fascinated.prism.minecraft.entry.EntryAddress;
import cc.fascinated.prism.minecraft.entry.EntryHostNormalizer;
import cc.fascinated.prism.minecraft.entry.EntryJoin;
import cc.fascinated.prism.minecraft.entry.PlatformDetector;
import cc.fascinated.prism.minecraft.entry.ProxyLinkMessage;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import java.net.InetSocketAddress;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Tracks the players connected through one proxy and reports their network entry, switches and quits. A platform
 * adapter turns its proxy's events into these calls, so every proxy reports the same facts.
 *
 * @param <P> the proxy's player object, compared by identity so two connections for one account stay apart
 */
public final class ProxySessions<P> {

	private static final String TIMEOUT_KICK_KEY = "disconnect.timeout";

	private final PluginRuntime<?> runtime;
	private final BooleanSupplier shuttingDown;
	private final PlatformDetector platformDetector;
	private final Map<P, Connection> connections = new IdentityHashMap<>();
	private volatile int onlineCount;

	/**
	 * Creates the tracker for one proxy.
	 *
	 * @param runtime the runtime that receives the entries, switches and quits
	 * @param shuttingDown whether the proxy is stopping, which marks quits as caused by the shutdown
	 * @param platformDetector classifies each entering player as Java or Bedrock
	 */
	public ProxySessions(PluginRuntime<?> runtime, BooleanSupplier shuttingDown, PlatformDetector platformDetector) {
		this.runtime = runtime;
		this.shuttingDown = shuttingDown;
		this.platformDetector = platformDetector;
	}

	/**
	 * Records a player who passed the proxy's login. The entry is reported later, on the first backend connect.
	 *
	 * @param player the proxy's player object
	 * @param playerUuid the player's authenticated UUID
	 * @param playerName the name as the proxy shows it
	 * @param rawVirtualHost the host the player connected to, not yet normalized, or null when unknown
	 * @param peerAddress supplies the player's own connection address; called only when geography is on, so the peer
	 * address is never read otherwise
	 * @param protocolVersion the player's protocol number, or empty when the proxy cannot supply it
	 */
	public synchronized void onLogin(P player, UUID playerUuid, String playerName, String rawVirtualHost,
		Supplier<InetSocketAddress> peerAddress, OptionalInt protocolVersion) {
		ClientIp address = runtime.geoEnabled() ? EntryAddress.numericPeer(peerAddress.get()) : null;
		connections.putIfAbsent(player, new Connection(playerUuid, playerName, EntryHostNormalizer.normalize(rawVirtualHost), address, protocolVersion));
	}

	/**
	 * Returns the plugin message that tells a backend its proxy's ID and its own name, so the backend can register
	 * itself under this proxy.
	 * It is signed with this proxy's API key.
	 *
	 * @param backend the backend the player was connected to
	 * @return the message body, or empty while the server has no registered ID or no usable config
	 */
	public Optional<byte[]> linkMessage(String backend) {
		UUID proxyId = runtime.serverId();
		ConfigRoot config = runtime.config();
		if (proxyId == null || config == null) {
			return Optional.empty();
		}
		return Optional.of(ProxyLinkMessage.signed(proxyId, backend, config.prism().apiKey).encode());
	}

	/**
	 * Handles a player who connected to a backend. The first backend is the network entry, and a later different backend
	 * is a switch.
	 *
	 * @param player the proxy's player object
	 * @param backend the backend the player is now on, already checked with {@link ProxyLinkMessage#validBackendName}
	 * @param firstConnect whether this is the player's first backend since they joined the proxy
	 * @param clientBrand the brand the player's client reported, or null when the proxy does not know it yet
	 */
	public synchronized void onBackendConnected(P player, String backend, boolean firstConnect, String clientBrand) {
		Connection connection = connections.get(player);
		if (connection == null) {
			return;
		}
		if (connection.backend == null) {
			if (firstConnect) {
				enter(connection, backend);
				reportEntry(connection, clientBrand);
			}
			return;
		}
		if (!connection.backend.equals(backend)) {
			reportEntry(connection, null);
			runtime.reportProxySwitch(connection.playerUuid, connection.id, connection.playerName, connection.backend, backend);
			connection.backend = backend;
		}
	}

	/**
	 * Handles a player who reached their first backend before the proxy learned their client brand. The entry is held
	 * until {@link #onClientBrand}, and a switch or quit before then reports it first, without a brand.
	 *
	 * @param player the proxy's player object
	 * @param backend the backend the player is now on, already checked with {@link ProxyLinkMessage#validBackendName}
	 */
	public synchronized void onEntryBeforeBrand(P player, String backend) {
		Connection connection = connections.get(player);
		if (connection != null && connection.backend == null) {
			enter(connection, backend);
		}
	}

	/**
	 * Reports the entry held by {@link #onEntryBeforeBrand}. Does nothing when no entry is held.
	 *
	 * @param player the proxy's player object
	 * @param clientBrand the brand the player's client reported, or null to report the entry without one
	 */
	public synchronized void onClientBrand(P player, String clientBrand) {
		Connection connection = connections.get(player);
		if (connection != null) {
			reportEntry(connection, clientBrand);
		}
	}

	/**
	 * Notes that the proxy disconnected a player from their backend, so their quit carries the kick reason.
	 *
	 * @param player the proxy's player object
	 * @param disconnected whether the kick ended the player's connection rather than sending them to another backend
	 * @param translationKey the translation key of the backend's kick reason, or null when the reason is not translatable;
	 * the game's timeout key is reported as a timeout, as the backend reports it. A timeout of the proxy's own connection
	 * to the client fires no kick on either proxy, so that quit stays {@code disconnected}
	 */
	public synchronized void onKick(P player, boolean disconnected, String translationKey) {
		Connection connection = connections.get(player);
		if (connection != null && disconnected) {
			connection.kickReason = TIMEOUT_KICK_KEY.equals(translationKey) ? "timed_out" : "kicked";
		}
	}

	/**
	 * Reports the quit of a player who had entered the network. A player who never reached a backend reports nothing.
	 *
	 * @param player the proxy's player object
	 * @param conflictingLogin whether the proxy ended this connection because the same account logged in again
	 */
	public synchronized void onDisconnect(P player, boolean conflictingLogin) {
		Connection connection = connections.remove(player);
		if (connection == null || connection.backend == null) {
			return;
		}
		reportEntry(connection, null);
		onlineCount--;
		runtime.reportProxyQuit(connection.playerUuid, connection.id, quitReason(connection, conflictingLogin));
	}

	/**
	 * Returns how many players have entered the network through this proxy and not quit yet.
	 *
	 * @return the online player count
	 */
	public int onlineCount() {
		return onlineCount;
	}

	private void enter(Connection connection, String backend) {
		connection.backend = backend;
		connection.entryBackend = backend;
		onlineCount++;
	}

	private void reportEntry(Connection connection, String clientBrand) {
		if (connection.entryBackend == null) {
			return;
		}
		ConfigRoot config = runtime.config();
		if (config != null) {
			runtime.reportProxyJoin(new EntryJoin(connection.id, connection.playerUuid, connection.playerName,
				EntryJoin.Layer.PROXY, config.sessions().rejoinGrace.toMillis(), connection.entryBackend, connection.host,
				platformDetector.detect(connection.playerUuid), connection.address, connection.protocolVersion, ClientBrand.normalize(clientBrand)));
		}
		connection.entryBackend = null;
		connection.host = null;
		connection.address = null;
	}

	private String quitReason(Connection connection, boolean conflictingLogin) {
		if (shuttingDown.getAsBoolean()) {
			return "proxy_shutdown";
		}
		if (conflictingLogin) {
			return "conflicting_login";
		}
		return connection.kickReason == null ? "disconnected" : connection.kickReason;
	}

	private static final class Connection {

		private final UUID id = UUID.randomUUID();
		private final UUID playerUuid;
		private final String playerName;
		private String host;
		private ClientIp address;
		private final OptionalInt protocolVersion;
		private String backend;
		private String entryBackend;
		private String kickReason;

		private Connection(UUID playerUuid, String playerName, String host, ClientIp address, OptionalInt protocolVersion) {
			this.playerUuid = playerUuid;
			this.playerName = playerName;
			this.host = host;
			this.address = address;
			this.protocolVersion = protocolVersion;
		}
	}
}
