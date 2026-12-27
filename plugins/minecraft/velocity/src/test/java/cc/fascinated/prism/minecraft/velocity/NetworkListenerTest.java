package cc.fascinated.prism.minecraft.velocity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.minecraft.entry.BedrockDetector;
import cc.fascinated.prism.minecraft.entry.PlatformDetector;
import cc.fascinated.prism.minecraft.entry.ProxyLinkMessage;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import cc.fascinated.prism.minecraft.velocity.listener.NetworkListener;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class NetworkListenerTest {

	private static final UUID PLAYER_UUID = UUID.fromString("3f1c2b4a-1234-7abc-8def-0123456789ab");
	private static final String PLAYER_NAME = "Prefix_PlayerOne";
	private static final String PEER_ADDRESS = "203.0.113.77";

	private final PluginHarness harness = new PluginHarness();
	private boolean shuttingDown;

	@AfterEach
	void stopRuntime() {
		if (harness.runtime != null) {
			harness.runtime.disable().join();
		}
	}

	@Test
	void reportsOneJoinSwitchAndQuitAndLinksEachBackend() throws IOException {
		AtomicInteger classifications = new AtomicInteger();
		NetworkListener listener = start(true, PlatformDetector.forDeployment(playerId -> {
			classifications.incrementAndGet();
			return PLAYER_UUID.equals(playerId);
		}, null, new PluginHarness.RecordingLog()));
		FakeConnection player = new FakeConnection("Example.COM.");
		listener.onPostLogin(new PostLoginEvent(player.player));
		assertTrue(points().isEmpty());
		assertEquals(0, listener.onlineCount());
		assertEquals(0, classifications.get());

		player.connect(listener, "lobby");
		harness.runtime.reload();
		listener.onServerPostConnect(new ServerPostConnectEvent(player.player, null));
		player.connect(listener, "survival");
		assertEquals(1, listener.onlineCount());
		player.disconnect(listener, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN);
		player.disconnect(listener, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN);

		assertEquals(List.of("network.join", "network.switch", "network.quit"), points().stream().map(Point::name).toList());
		assertEquals(Map.of("layer", "proxy", "player_uuid", PLAYER_UUID.toString(), "player_name", PLAYER_NAME, "to_server", "lobby", "join_host", "example.com",
			"rejoin_grace_ms", 60_000L, "platform", "bedrock", "client_brand", "vanilla", "version", 761), points().get(0).properties());
		assertEquals(1, classifications.get());
		assertEquals(Map.of("layer", "proxy", "player_uuid", PLAYER_UUID.toString(), "player_name", PLAYER_NAME, "from_server", "lobby", "to_server", "survival"),
			points().get(1).properties());
		assertEquals(Map.of("layer", "proxy", "player_uuid", PLAYER_UUID.toString(), "player_name", PLAYER_NAME, "from_server", "survival", "reason", "disconnected"),
			points().get(2).properties());
		assertTrue(points().stream().allMatch(point -> PLAYER_UUID.toString().equals(point.actor().id())));
		assertEquals(1, harness.last().clientIps.size());
		assertEquals(0, listener.onlineCount());
		assertEquals(3, player.links.size());
		assertLink(player.links.getFirst(), "lobby");
		assertLink(player.links.getLast(), "survival");
	}

	@Test
	void loginWithoutABackendReportsNothing() {
		NetworkListener listener = start(true);
		FakeConnection player = new FakeConnection("example.com");
		player.disconnect(listener, DisconnectEvent.LoginStatus.CANCELLED_BY_PROXY);
		listener.onPostLogin(new PostLoginEvent(player.player));
		player.disconnect(listener, DisconnectEvent.LoginStatus.PRE_SERVER_JOIN);

		assertTrue(points().isEmpty());
		assertTrue(player.links.isEmpty());
		assertEquals(0, listener.onlineCount());
	}

	@Test
	void geographyOffNeverReadsOrSendsThePeerAddress() {
		NetworkListener listener = start(false);
		FakeConnection player = new FakeConnection("example.com");
		listener.onPostLogin(new PostLoginEvent(player.player));
		player.connect(listener, "lobby");

		assertEquals(0, player.peerReads);
		assertTrue(harness.last().clientIps.isEmpty());
		assertFalse(points().getFirst().properties().containsKey("client_ip"));
		assertFalse(harness.log.all().toString().contains(PEER_ADDRESS));
	}

	@Test
	void handlesPlayerLinkWithoutForwardingIt() {
		NetworkListener listener = start(false);
		FakeConnection player = new FakeConnection(null);
		PluginMessageEvent forgedLink = new PluginMessageEvent(player.player, player.serverConnection, NetworkListener.LINK_CHANNEL, new byte[0]);
		PluginMessageEvent backendLink = new PluginMessageEvent(player.serverConnection, player.player, NetworkListener.LINK_CHANNEL, new byte[0]);

		listener.onPluginMessage(forgedLink);
		listener.onPluginMessage(backendLink);

		assertFalse(forgedLink.getResult().isAllowed());
		assertTrue(backendLink.getResult().isAllowed());
	}

	@Test
	void mapsBackendKicksAndProxyShutdownToBoundedReasons() {
		NetworkListener listener = start(false);
		FakeConnection kicked = new FakeConnection(null);
		listener.onPostLogin(new PostLoginEvent(kicked.player));
		kicked.connect(listener, "lobby");
		listener.onKick(new KickedFromServerEvent(kicked.player, kicked.current, Component.text("custom reason"),
			false, KickedFromServerEvent.DisconnectPlayer.create(Component.text("custom reason"))));
		kicked.disconnect(listener, DisconnectEvent.LoginStatus.PRE_SERVER_JOIN);
		assertEquals("kicked", points().getLast().properties().get("reason"));

		FakeConnection online = new FakeConnection(null);
		listener.onPostLogin(new PostLoginEvent(online.player));
		online.connect(listener, "survival");
		shuttingDown = true;
		online.disconnect(listener, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN);
		assertEquals("proxy_shutdown", points().getLast().properties().get("reason"));
	}

	@Test
	void regressionABackendTimeoutKickIsReportedAsTimedOut() {
		NetworkListener listener = start(false);
		FakeConnection player = new FakeConnection(null);
		listener.onPostLogin(new PostLoginEvent(player.player));
		player.connect(listener, "lobby");
		Component reason = Component.translatable("disconnect.timeout");

		listener.onKick(new KickedFromServerEvent(player.player, player.current, reason,
			false, KickedFromServerEvent.DisconnectPlayer.create(reason)));
		player.disconnect(listener, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN);

		assertEquals("timed_out", points().getLast().properties().get("reason"));
	}

	@Test
	void conflictingConnectionDoesNotCloseTheReplacement() {
		NetworkListener listener = start(false);
		FakeConnection original = new FakeConnection(null);
		listener.onPostLogin(new PostLoginEvent(original.player));
		original.connect(listener, "lobby");

		FakeConnection replacement = new FakeConnection(null);
		listener.onPostLogin(new PostLoginEvent(replacement.player));
		replacement.connect(listener, "survival");
		original.disconnect(listener, DisconnectEvent.LoginStatus.CONFLICTING_LOGIN);
		replacement.disconnect(listener, DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN);

		assertEquals(List.of("network.join", "network.quit", "network.join", "network.quit"),
			points().stream().map(Point::name).toList());
		assertEquals("conflicting_login", points().get(1).properties().get("reason"));
		assertEquals("survival", points().getLast().properties().get("from_server"));
	}

	private NetworkListener start(boolean geoEnabled) {
		return start(geoEnabled, BedrockDetector.create(false, false, new PluginHarness.RecordingLog()));
	}

	private NetworkListener start(boolean geoEnabled, PlatformDetector platformDetector) {
		String text = PluginHarness.configText("Proxy", PluginHarness.SERVER_ID);
		harness.start(text.replace("enabled: true", "enabled: " + geoEnabled));
		return new NetworkListener(harness.runtime, () -> shuttingDown, platformDetector);
	}

	private List<Point> points() {
		return harness.last().points;
	}

	private static void assertLink(byte[] message, String backend) throws IOException {
		try (DataInputStream data = new DataInputStream(new ByteArrayInputStream(message))) {
			assertEquals(PluginHarness.SERVER_ID, data.readUTF());
			assertEquals(backend, data.readUTF());
		}
		assertTrue(ProxyLinkMessage.decode(message).signedWith(PluginHarness.API_KEY));
	}

	private static <Type> Type fake(Class<Type> type, InvocationHandler handler) {
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
	}

	private static final class FakeConnection {

		private final Player player;
		private final ServerConnection serverConnection;
		private final List<byte[]> links = new ArrayList<>();
		private RegisteredServer current;
		private int peerReads;

		private FakeConnection(String host) {
			serverConnection = fake(ServerConnection.class, (proxy, method, arguments) -> switch (method.getName()) {
				case "getServerInfo" -> current.getServerInfo();
				case "sendPluginMessage" -> {
					assertEquals(ProxyLinkMessage.CHANNEL, NetworkListener.LINK_CHANNEL.getId());
					assertEquals(NetworkListener.LINK_CHANNEL, arguments[0]);
					links.add((byte[]) arguments[1]);
					yield true;
				}
				default -> throw new UnsupportedOperationException(method.getName());
			});
			player = fake(Player.class, (proxy, method, arguments) -> switch (method.getName()) {
				case "getUniqueId" -> PLAYER_UUID;
				case "getUsername" -> PLAYER_NAME;
				case "hasPermission" -> false;
				case "getVirtualHost" -> Optional.ofNullable(host).map(name -> InetSocketAddress.createUnresolved(name, 25565));
				case "getRemoteAddress" -> {
					peerReads++;
					yield new InetSocketAddress(PEER_ADDRESS, 25565);
				}
				case "getCurrentServer" -> current == null ? Optional.empty() : Optional.of(serverConnection);
				case "getClientBrand" -> "Vanilla";
				case "getProtocolVersion" -> ProtocolVersion.MINECRAFT_1_19_3;
				default -> throw new UnsupportedOperationException(method.getName());
			});
		}

		private void connect(NetworkListener listener, String backend) {
			RegisteredServer previous = current;
			ServerInfo info = new ServerInfo(backend, InetSocketAddress.createUnresolved("localhost", 25565));
			current = fake(RegisteredServer.class, (proxy, method, arguments) -> {
				if (method.getName().equals("getServerInfo")) {
					return info;
				}
				throw new UnsupportedOperationException(method.getName());
			});
			listener.onServerPostConnect(new ServerPostConnectEvent(player, previous));
		}

		private void disconnect(NetworkListener listener, DisconnectEvent.LoginStatus status) {
			current = null;
			listener.onDisconnect(new DisconnectEvent(player, status));
		}
	}
}
