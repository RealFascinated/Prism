package cc.fascinated.prism.minecraft.bungee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.minecraft.bungee.listener.NetworkListener;
import cc.fascinated.prism.minecraft.entry.BedrockDetector;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.md_5.bungee.api.chat.TranslatableComponent;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.PendingConnection;
import net.md_5.bungee.api.connection.ProxiedPlayer;
import net.md_5.bungee.api.connection.Server;
import net.md_5.bungee.api.event.PlayerDisconnectEvent;
import net.md_5.bungee.api.event.PluginMessageEvent;
import net.md_5.bungee.api.event.PostLoginEvent;
import net.md_5.bungee.api.event.ServerKickEvent;
import net.md_5.bungee.api.event.ServerSwitchEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class NetworkListenerTest {

	private static final UUID PLAYER_UUID = UUID.fromString("3f1c2b4a-1234-7abc-8def-0123456789ab");

	private final PluginHarness harness = new PluginHarness();
	private final List<Runnable> timeouts = new ArrayList<>();
	private final StoppableProxy proxy = new StoppableProxy();

	@AfterEach
	void stopRuntime() {
		if (harness.runtime != null) {
			harness.runtime.disable().join();
		}
	}

	@Test
	void regressionEntryCarriesTheBrandSentAfterTheFirstBackendConnect() {
		NetworkListener listener = start();
		ProxiedPlayer player = player();
		enter(listener, player);
		assertTrue(points().isEmpty());

		byte[] brand = "\u0007vanilla".getBytes(StandardCharsets.UTF_8);
		listener.onPluginMessage(new PluginMessageEvent(player, fake(Server.class, (instance, method, arguments) -> null), "minecraft:brand", brand));
		timeouts.forEach(Runnable::run);

		assertEquals(List.of("network.join"), points().stream().map(Point::name).toList());
		assertEquals("vanilla", points().getFirst().properties().get("client_brand"));
	}

	@Test
	void entryWithoutABrandIsReportedOnceAfterTheWait() {
		NetworkListener listener = start();
		enter(listener, player());

		timeouts.forEach(Runnable::run);
		timeouts.forEach(Runnable::run);

		assertEquals(List.of("network.join"), points().stream().map(Point::name).toList());
		assertFalse(points().getFirst().properties().containsKey("client_brand"));
	}

	@Test
	void regressionQuitWhileTheProxyStopsReportsEntryThenProxyShutdown() {
		NetworkListener listener = start();
		ProxiedPlayer player = player();
		enter(listener, player);

		proxy.isRunning = false;
		listener.onPlayerDisconnect(new PlayerDisconnectEvent(player));

		assertEquals(List.of("network.join", "network.quit"), points().stream().map(Point::name).toList());
		assertEquals("proxy_shutdown", points().getLast().properties().get("reason"));
	}

	@Test
	void regressionABackendTimeoutKickIsReportedAsTimedOut() {
		NetworkListener listener = start();
		ProxiedPlayer player = player();
		enter(listener, player);

		listener.onServerKick(new ServerKickEvent(player, null, new TranslatableComponent("disconnect.timeout"), null,
			ServerKickEvent.State.CONNECTED));
		listener.onPlayerDisconnect(new PlayerDisconnectEvent(player));

		assertEquals("timed_out", points().getLast().properties().get("reason"));
	}

	private NetworkListener start() {
		harness.start(PluginHarness.configText("Proxy", PluginHarness.SERVER_ID));
		return new NetworkListener(harness.runtime, ProxyShutdown.detector(proxy),
			BedrockDetector.create(false, false, new PluginHarness.RecordingLog()), timeouts::add);
	}

	private static void enter(NetworkListener listener, ProxiedPlayer player) {
		listener.onPostLogin(new PostLoginEvent(player, null, null));
		listener.onServerSwitch(new ServerSwitchEvent(player, null));
	}

	private List<Point> points() {
		return harness.last().points;
	}

	private static ProxiedPlayer player() {
		PendingConnection connection = fake(PendingConnection.class, (instance, method, arguments) -> switch (method.getName()) {
			case "getVirtualHost" -> null;
			case "getVersion" -> 767;
			default -> throw new UnsupportedOperationException(method.getName());
		});
		ServerInfo info = fake(ServerInfo.class, (instance, method, arguments) -> "lobby");
		Server server = fake(Server.class, (instance, method, arguments) -> info);
		return fake(ProxiedPlayer.class, (instance, method, arguments) -> switch (method.getName()) {
			case "getPendingConnection" -> connection;
			case "getAddress" -> new InetSocketAddress("203.0.113.77", 25565);
			case "getUniqueId" -> PLAYER_UUID;
			case "getName" -> "PlayerOne";
			case "getServer" -> server;
			case "hasPermission" -> false;
			case "getClientBrand" -> null;
			default -> throw new UnsupportedOperationException(method.getName());
		});
	}

	private static <Type> Type fake(Class<Type> type, InvocationHandler handler) {
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
	}

	/** Stands in for the proxy server class, which is not part of the plugin API. */
	public static final class StoppableProxy {

		public volatile boolean isRunning = true;
	}
}
