package cc.fascinated.prism.minecraft.paper.listener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.fascinated.prism.client.Actor;
import cc.fascinated.prism.client.ClientIp;
import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.ServerRegistration;
import cc.fascinated.prism.client.ServerRegistrationResult;
import cc.fascinated.prism.client.delivery.ConnectionHealth;
import cc.fascinated.prism.client.delivery.ConnectionState;
import cc.fascinated.prism.client.delivery.DeliveryCounts;
import cc.fascinated.prism.client.delivery.DeliveryStats;
import cc.fascinated.prism.client.lifecycle.ActivitySource;
import cc.fascinated.prism.client.lifecycle.ActivityWindow;
import cc.fascinated.prism.client.lifecycle.ActorLifecycle;
import cc.fascinated.prism.client.lifecycle.LifecycleOptions;
import cc.fascinated.prism.minecraft.config.DiskConfigStore;
import cc.fascinated.prism.minecraft.config.PaperConfig;
import cc.fascinated.prism.minecraft.destination.PrismDestination;
import cc.fascinated.prism.minecraft.entry.PlatformDetector;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.paper.PingCollector;
import cc.fascinated.prism.minecraft.paper.entry.EntryOwnership;
import cc.fascinated.prism.minecraft.paper.entry.ProxyLink;
import cc.fascinated.prism.minecraft.paper.scheduler.ServerTasks;
import cc.fascinated.prism.minecraft.paper.support.PaperTestSupport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;
import org.mockbukkit.mockbukkit.simulate.entity.PlayerSimulation;

final class PaperListenersTest {

	@TempDir
	Path serverRoot;

	private ServerMock server;
	private PluginRuntime<PaperConfig> runtime;
	private RecordingDestination destination;

	@BeforeEach
	void setUp() {
		server = MockBukkit.mock();
		destination = new RecordingDestination();
	}

	@AfterEach
	void tearDown() {
		try {
			if (runtime != null) {
				runtime.disable();
			}
		} finally {
			MockBukkit.unmock();
		}
	}

	@Test
	void joinAndDisconnectReportTheBackendPlayer() throws IOException {
		PlayerMock player = joinPlayer(false);

		Point join = event("player.join");
		assertEquals(actor(player), join.actor());
		assertEquals("backend", join.properties().get("layer"));
		assertEquals(player.getName(), join.properties().get("player_name"));
		assertEquals(player.getWorld().getName(), join.properties().get("world"));
		assertEquals(server.getMinecraftVersion(), join.properties().get("game_version"));
		assertTrue(destination.points.stream().noneMatch((point) -> "network.join".equals(point.name())));

		assertTrue(player.disconnect());

		Point quit = event("player.quit");
		assertEquals(actor(player), quit.actor());
		assertEquals("backend", quit.properties().get("layer"));
		assertEquals("disconnected", quit.properties().get("reason"));
	}

	@Test
	void directEntryClassifiesTheRuntimeIdAndKeepsTheExactPlayerName() throws IOException {
		writeForwardingSettings(false);
		AtomicReference<UUID> classifiedPlayer = new AtomicReference<>();
		PlatformDetector detector = PlatformDetector.forDeployment(null, playerId -> {
			classifiedPlayer.set(playerId);
			return true;
		}, new PaperTestSupport.RecordingLog());

		PlayerMock player = joinPlayer(false, "Prefix_Alex", detector);

		Point entry = event("network.join");
		assertEquals("direct", entry.properties().get("layer"));
		assertEquals("bedrock", entry.properties().get("platform"));
		assertEquals("Prefix_Alex", entry.properties().get("player_name"));
		assertEquals(actor(player), entry.actor());
		assertEquals(player.getUniqueId(), classifiedPlayer.get());
		assertFalse(event("player.join").properties().containsKey("platform"));
	}

	@Test
	void forwardedPlayerJoinsWithoutClassifyingPlatform() throws IOException {
		writeForwardingSettings(true);
		PlatformDetector detector = PlatformDetector.forDeployment(playerId -> {
			throw new AssertionError("Velocity owns entry");
		}, null, new PaperTestSupport.RecordingLog());

		PlayerMock player = joinPlayer(false, "Prefix_Alex", detector);

		assertEquals(actor(player), event("player.join").actor());
		assertFalse(event("player.join").properties().containsKey("platform"));
		assertTrue(destination.points.stream().noneMatch(point -> point.name().equals("network.join")));
	}

	@Test
	void deathReportsTheDamageTypeAndWorld() throws IOException {
		PlayerMock player = joinPlayer(false);

		player.setHealth(0);

		Point death = event("player.death");
		assertEquals(actor(player), death.actor());
		assertEquals(Map.of(
			"layer", "backend",
			"player_uuid", player.getUniqueId().toString(),
			"player_name", player.getName(),
			"world", player.getWorld().getName(),
			"damage_type", "minecraft:generic"
		), death.properties());
	}

	@Test
	void movingCountsAsActivityWithCountInputOff() throws IOException {
		PlayerMock player = joinPlayer(false);

		new PlayerSimulation(player).simulatePlayerMove(player.getLocation().add(1, 0, 0));

		assertTrue(activeMillis(player) > 0);
	}

	@Test
	void testNonMovementDoesNotCountAsActivity() throws IOException {
		PlayerMock player = joinPlayer(true);

		assertTrue(player.teleport(player.getLocation().add(8, 0, 0), TeleportCause.PLUGIN));
		assertEquals(0, activeMillis(player));

		Location turned = player.getLocation();
		turned.setYaw(turned.getYaw() + 90);
		new PlayerSimulation(player).simulatePlayerMove(turned);
		assertEquals(0, activeMillis(player));
	}


	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void interactionCountsOnlyWhenCountInputIsEnabled(boolean countInput) throws IOException {
		PlayerMock player = joinPlayer(countInput);

		Block clicked = player.getWorld().getBlockAt(player.getLocation().subtract(0, 1, 0));
		clicked.setType(Material.STONE);
		assertTrue(new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, new ItemStack(Material.STICK), clicked, BlockFace.UP).callEvent());

		assertEquals(countInput, activeMillis(player) > 0);
	}

	private void writeForwardingSettings(boolean velocityEnabled) throws IOException {
		Files.createDirectories(serverRoot.resolve("config"));
		Files.writeString(serverRoot.resolve("config/paper-global.yml"),
			"proxies:\n  velocity:\n    enabled: " + velocityEnabled + "\n");
		Files.writeString(serverRoot.resolve("spigot.yml"), "settings:\n  bungeecord: false\n");
	}

	private PlayerMock joinPlayer(boolean countInput) throws IOException {
		return joinPlayer(countInput, "Alex", PlatformDetector.forDeployment(null, null, new PaperTestSupport.RecordingLog()));
	}

	private PlayerMock joinPlayer(boolean countInput, String playerName, PlatformDetector platformDetector) throws IOException {
		PluginMock plugin = MockBukkit.createMockPlugin();
		Path configFile = serverRoot.resolve("config.yml");
		Files.writeString(configFile,
			PaperTestSupport.configText(false) + """
				sessions:
				  count-input: %s
				""".formatted(countInput)
		);
		PaperTestSupport.FakeScheduler scheduler = new PaperTestSupport.FakeScheduler();
		runtime = PaperTestSupport.runtime(scheduler, new PaperTestSupport.RecordingLog(), new DiskConfigStore(configFile), (config) -> destination);
		runtime.enable();
		assertTrue(runtime.status().exportsEnabled(), () -> runtime.status().faults().toString());
		EntryOwnership ownership = new EntryOwnership(runtime, scheduler, serverRoot);
		ownership.resolve();
		ProxyLink proxyLink = new ProxyLink(runtime, scheduler, ownership);
		server.getPluginManager().registerEvents(
			new PlayerListener(runtime, ownership, proxyLink, ServerTasks.create(plugin), platformDetector,
				new PingCollector()), plugin);
		server.getPluginManager().registerEvents(new ActivityListener(runtime), plugin);
		return server.addPlayer(playerName);
	}

	private Point event(String name) {
		List<Point> matching = destination.points.stream().filter((point) -> point.name().equals(name)).toList();
		assertEquals(1, matching.size(), name);
		return matching.getFirst();
	}

	private static Actor actor(PlayerMock player) {
		return new Actor("player", player.getUniqueId().toString());
	}

	/**
	 * Reads activity through a point just after the action so a mark can contribute whole milliseconds without a sleep.
	 *
	 * @param player the joined player whose activity was measured
	 * @return the total active milliseconds in the drained windows
	 */
	private long activeMillis(PlayerMock player) {
		long windowEnd = System.nanoTime() + Duration.ofMillis(10).toNanos();
		return destination.activitySource.drain(actor(player), windowEnd).stream().mapToLong(ActivityWindow::activeMillis).sum();
	}

	private static final class RecordingDestination implements PrismDestination {

		private final List<Point> points = new CopyOnWriteArrayList<>();
		private ActivitySource activitySource;

		@Override
		public CompletableFuture<ServerRegistrationResult> registerServer(ServerRegistration registration) {
			return CompletableFuture.completedFuture(new ServerRegistrationResult.Registered(registration.identity(), Instant.EPOCH));
		}

		@Override
		public boolean queuePoint(Point point) {
			return points.add(point);
		}

		@Override
		public boolean queuePointWithClientIp(Point point, ClientIp clientIp) {
			throw new AssertionError("Entry reporting is disabled for these tests.");
		}

		@Override
		public ConnectionHealth health() {
			return new ConnectionHealth(ConnectionState.OK, null, null, null, null);
		}

		@Override
		public DeliveryStats deliveryStats() {
			DeliveryCounts none = new DeliveryCounts(0, 0);
			return new DeliveryStats(none, none, none, none, none, none, none, 0, null, null, null, "v1");
		}

		@Override
		public CompletableFuture<Void> closeAsync() {
			return CompletableFuture.completedFuture(null);
		}

		@Override
		public ActorLifecycle lifecycle(LifecycleOptions options, ActivitySource source) {
			activitySource = source;
			return new ActorLifecycle((point, clientIp) -> queuePoint(point), options, source, System::nanoTime);
		}

		@Override
		public boolean traits(Actor actor, Map<String, Object> traits) {
			return true;
		}
	}
}
