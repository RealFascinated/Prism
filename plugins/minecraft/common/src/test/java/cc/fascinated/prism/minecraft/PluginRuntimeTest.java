package cc.fascinated.prism.minecraft;

import cc.fascinated.prism.client.ClientIp;
import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.PrismError;
import cc.fascinated.prism.client.ServerRegistration;
import cc.fascinated.prism.client.ServerRegistrationResult;
import cc.fascinated.prism.client.delivery.ConnectionState;
import cc.fascinated.prism.client.delivery.DeliveryError;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class PluginRuntimeTest {

	private static final String SERVER_ID = "0190f2a4-7c1e-7d2a-8b3c-4d5e6f708192";
	private static final String API_KEY = "secret-key-value";
	private static final String PLAYER_NAME = "Prefix_PlayerOne";
	private static final String CLIENT_ADDRESS = "203.0.113.77";
	private static final String ID_COMMENT = "# Leave this ID alone. Do not copy it to another server. Delete this line to get a new ID.";

	private List<FakePrismDestination> destinations;
	private ManualScheduler scheduler;
	private RecordingLog log;
	private MemoryConfigFile configFile;
	private PluginRuntime runtime;
	private ConnectionState nextState = ConnectionState.OK;
	private Function<ServerRegistration, ServerRegistrationResult> nextResponder = FakePrismDestination::accepted;

	@BeforeEach
	void setUp() {
		destinations = new ArrayList<>();
		scheduler = new ManualScheduler();
		log = new RecordingLog();
	}

	@Test
	void testEnableRegistersConfiguredIdentityAndName() {
		startRuntime(configText("Survival", SERVER_ID));

		FakePrismDestination destination = destinations.get(0);
		Assertions.assertEquals(1, destination.registrations.size());
		Assertions.assertEquals(SERVER_ID, destination.registrations.get(0).identity().id().toString());
		Assertions.assertEquals("Survival", destination.registrations.get(0).name());
		Assertions.assertTrue(runtime.status().exportsEnabled());
		Assertions.assertTrue(runtime.status().faults().isEmpty());
		Assertions.assertEquals(Duration.ofMinutes(5), scheduler.interval);
	}

	@Test
	void testRenameKeepsIdentityAndConnection() {
		startRuntime(configText("Survival", SERVER_ID));

		configFile.replaceText(configText("Lobby", SERVER_ID));
		runtime.reload();

		Assertions.assertEquals(1, destinations.size());
		Assertions.assertEquals(2, destinations.get(0).registrations.size());
		ServerRegistration renamed = destinations.get(0).registrations.get(1);
		Assertions.assertEquals("Lobby", renamed.name());
		Assertions.assertEquals(SERVER_ID, renamed.identity().id().toString());
		Assertions.assertFalse(destinations.get(0).closed);
	}

	@Test
	void testChangedKeyOpensNewConnectionAndClosesOld() {
		startRuntime(configText("Survival", SERVER_ID));

		configFile.replaceText(configText("Survival", SERVER_ID).replace(API_KEY, "rotated-key-value"));
		runtime.reload();

		Assertions.assertEquals(2, destinations.size());
		Assertions.assertTrue(destinations.get(0).closed);
		Assertions.assertEquals(1, destinations.get(1).registrations.size());
	}

	@Test
	void testRegistrationRetriesOnTimerAndResumesExports() {
		failNextRegistrationsWith(ConnectionState.UNREACHABLE);
		startRuntime(configText("Survival", SERVER_ID));

		PluginStatus failed = runtime.status();
		Assertions.assertFalse(failed.exportsEnabled());
		Assertions.assertEquals(PluginFault.Kind.UNREACHABLE, failed.faults().get(0).kind());
		Assertions.assertNull(failed.lastRegisteredAt());

		destinations.get(0).responder = FakePrismDestination::accepted;
		scheduler.fire();

		PluginStatus recovered = runtime.status();
		Assertions.assertTrue(recovered.exportsEnabled());
		Assertions.assertTrue(recovered.faults().isEmpty());
		Assertions.assertNotNull(recovered.lastRegisteredAt());
		Assertions.assertEquals(PluginFault.Kind.UNREACHABLE, recovered.lastFault().kind());
		Assertions.assertEquals(2, destinations.get(0).registrations.size());
	}

	@Test
	void testClonedConfigIsRejectedWithoutRegeneratingId() {
		rejectNextRegistrationsWith(ConnectionState.OK);
		startRuntime(configText("Survival", SERVER_ID));

		PluginStatus status = runtime.status();
		Assertions.assertFalse(status.exportsEnabled());
		Assertions.assertEquals(PluginFault.Kind.REJECTED, status.faults().get(0).kind());
		Assertions.assertEquals(SERVER_ID, destinations.get(0).registrations.get(0).identity().id().toString());
		Assertions.assertTrue(configFile.currentText().contains("id: \"" + SERVER_ID + "\""));
		Assertions.assertEquals(0, configFile.writeCount());
	}

	@Test
	void testUnauthorizedFaultNamesTheKey() {
		rejectNextRegistrationsWith(ConnectionState.UNAUTHORIZED);
		startRuntime(configText("Survival", SERVER_ID));

		PluginFault fault = runtime.status().faults().get(0);
		Assertions.assertEquals(PluginFault.Kind.UNAUTHORIZED, fault.kind());
		Assertions.assertEquals("prism.api-key", fault.setting());
	}

	@Test
	void testInvalidConfigNeverRegisters() {
		String invalid = configText("Survival", SERVER_ID).replace("https://analytics.example.com/api", "ftp://analytics.example.com/api");
		startRuntime(invalid);

		Assertions.assertTrue(destinations.isEmpty());
		PluginStatus status = runtime.status();
		Assertions.assertFalse(status.exportsEnabled());
		Assertions.assertEquals("prism.url", status.faults().get(0).setting());
	}

	@Test
	void testEntryReporterNeverResendsAnExistingConnection() {
		startRuntime(configText("Survival", SERVER_ID));
		EntryJoin join = proxyJoin(UUID.randomUUID(), CLIENT_ADDRESS);

		Assertions.assertTrue(runtime.reportJoin(join));
		Assertions.assertFalse(runtime.reportJoin(join));

		FakePrismDestination destination = destinations.get(0);
		Assertions.assertEquals(1, destination.points.size());
		Point point = destination.points.get(0);
		Assertions.assertEquals("network.join", point.name());
		Assertions.assertEquals("proxy", point.properties().get("layer"));
		Assertions.assertEquals("lobby", point.properties().get("to_server"));
		Assertions.assertEquals(60_000L, point.properties().get("rejoin_grace_ms"));
		Assertions.assertEquals("example.com", point.properties().get("join_host"));
		Assertions.assertEquals("java", point.properties().get("platform"));
		Assertions.assertEquals("player", point.actor().kind());
		Assertions.assertEquals(join.playerUuid().toString(), point.actor().id());
		Assertions.assertEquals(1, destination.clientIps.size());
	}

	@Test
	void testEntryReporterSendsNoAddressWhenGeoIsDisabled() {
		startRuntime(configText("Survival", SERVER_ID).replace("enabled: true", "enabled: false"));

		Assertions.assertTrue(runtime.reportJoin(proxyJoin(UUID.randomUUID(), null)));

		FakePrismDestination destination = destinations.get(0);
		Assertions.assertEquals(1, destination.points.size());
		Assertions.assertTrue(destination.clientIps.isEmpty());
	}

	@Test
	void testEntriesAreDroppedWhileRegistrationFails() {
		failNextRegistrationsWith(ConnectionState.TEMPORARILY_UNAVAILABLE);
		startRuntime(configText("Survival", SERVER_ID));

		Assertions.assertFalse(runtime.reportJoin(proxyJoin(UUID.randomUUID(), null)));
		Assertions.assertTrue(destinations.get(0).points.isEmpty());
	}

	@Test
	void testNoSecretsNameOrAddressAreLogged() {
		rejectNextRegistrationsWith(ConnectionState.UNAUTHORIZED);
		startRuntime(configText("Survival", SERVER_ID));
		destinations.get(0).responder = FakePrismDestination::accepted;
		scheduler.fire();
		runtime.reportJoin(proxyJoin(UUID.randomUUID(), CLIENT_ADDRESS));

		String everything = String.join("\n", log.lines) + runtime.status() + destinations.get(0).registrations;
		Assertions.assertFalse(log.lines.isEmpty());
		Assertions.assertFalse(String.join("\n", log.lines).contains(API_KEY));
		Assertions.assertFalse(String.join("\n", log.lines).contains(CLIENT_ADDRESS));
		Assertions.assertFalse(String.join("\n", log.lines).contains(PLAYER_NAME));
		Assertions.assertFalse(everything.contains(CLIENT_ADDRESS));
	}

	@Test
	void testDisableStopsTimerAndClosesConnection() {
		startRuntime(configText("Survival", SERVER_ID));

		runtime.disable();

		Assertions.assertTrue(scheduler.cancelled);
		Assertions.assertTrue(destinations.get(0).closed);
		Assertions.assertFalse(runtime.status().exportsEnabled());
	}

	private void failNextRegistrationsWith(ConnectionState state) {
		nextState = state;
		nextResponder = FakePrismDestination::failed;
	}

	private void rejectNextRegistrationsWith(ConnectionState state) {
		nextState = state;
		nextResponder = FakePrismDestination::rejected;
	}

	private void startRuntime(String text) {
		configFile = new MemoryConfigFile(text, text);
		PluginPlatform platform = new PluginPlatform(
			configFile,
			scheduler,
			(config) -> {
				FakePrismDestination destination = new FakePrismDestination(nextState, nextResponder);
				destinations.add(destination);
				return destination;
			},
			log,
			"Paper",
			"1.21.11",
			"0.1.0"
		);
		runtime = new PluginRuntime(platform);
		runtime.enable();
	}

	private static EntryJoin proxyJoin(UUID connectionId, String clientAddress) {
		return new EntryJoin(
			connectionId,
			UUID.fromString("3f1c2b4a-1234-7abc-8def-0123456789ab"),
			PLAYER_NAME,
			EntryJoin.Layer.PROXY,
			60_000L,
			"lobby",
			"Example.com.",
			"java",
			clientAddress == null ? null : new ClientIp(clientAddress)
		);
	}

	private static String configText(String serverName, String serverId) {
		return """
			prism:
			  url: "https://analytics.example.com/api"
			  api-key: "%s"
			server:
			  name: "%s"
			  %s
			  id: "%s"
			geo:
			  enabled: true
			""".formatted(API_KEY, serverName, ID_COMMENT, serverId);
	}

	private static final class FakePrismDestination implements PrismDestination {

		private final List<ServerRegistration> registrations = new ArrayList<>();
		private final List<Point> points = new ArrayList<>();
		private final List<ClientIp> clientIps = new ArrayList<>();
		private Function<ServerRegistration, ServerRegistrationResult> responder;
		private final ConnectionState state;
		private boolean closed;

		private FakePrismDestination(ConnectionState state, Function<ServerRegistration, ServerRegistrationResult> responder) {
			this.state = state;
			this.responder = responder;
		}

		private static ServerRegistrationResult accepted(ServerRegistration registration) {
			return new ServerRegistrationResult.Registered(registration.identity(), Instant.now());
		}

		private static ServerRegistrationResult failed(ServerRegistration registration) {
			return new ServerRegistrationResult.Failed(registration.identity(),
				new DeliveryError(PrismError.Reason.RETRIES_EXHAUSTED, 0, "no answer", Instant.now()));
		}

		private static ServerRegistrationResult rejected(ServerRegistration registration) {
			return new ServerRegistrationResult.Failed(registration.identity(),
				new DeliveryError(PrismError.Reason.REGISTRATION_REJECTED, 409, "conflict", Instant.now()));
		}

		@Override
		public CompletableFuture<ServerRegistrationResult> registerServer(ServerRegistration registration) {
			registrations.add(registration);
			return CompletableFuture.completedFuture(responder.apply(registration));
		}

		@Override
		public boolean queuePoint(Point point) {
			points.add(point);
			return true;
		}

		@Override
		public boolean queuePointWithClientIp(Point point, ClientIp clientIp) {
			points.add(point);
			clientIps.add(clientIp);
			return true;
		}

		@Override
		public ConnectionState connectionState() {
			return state;
		}

		@Override
		public CompletableFuture<Void> closeAsync() {
			closed = true;
			return CompletableFuture.completedFuture(null);
		}
	}

	private static final class ManualScheduler implements PluginScheduler {

		private final List<Runnable> tasks = new ArrayList<>();
		private Duration interval;
		private boolean cancelled;

		@Override
		public Runnable scheduleRepeating(Duration interval, Runnable task) {
			this.interval = interval;
			tasks.add(task);
			return () -> cancelled = true;
		}

		private void fire() {
			for (Runnable task : List.copyOf(tasks)) {
				task.run();
			}
		}
	}

	private static final class RecordingLog implements PluginLog {

		private final List<String> lines = new ArrayList<>();

		@Override
		public void info(String message) {
			lines.add(message);
		}

		@Override
		public void warn(String message) {
			lines.add(message);
		}
	}
}
