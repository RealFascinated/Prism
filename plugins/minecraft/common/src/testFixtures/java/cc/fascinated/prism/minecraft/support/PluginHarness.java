package cc.fascinated.prism.minecraft.support;

import cc.fascinated.prism.client.Actor;
import cc.fascinated.prism.client.ClientIp;
import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.PrismError;
import cc.fascinated.prism.client.ServerRegistration;
import cc.fascinated.prism.client.ServerRegistrationResult;
import cc.fascinated.prism.client.delivery.ConnectionHealth;
import cc.fascinated.prism.client.delivery.ConnectionState;
import cc.fascinated.prism.client.delivery.DeliveryCounts;
import cc.fascinated.prism.client.delivery.DeliveryError;
import cc.fascinated.prism.client.delivery.DeliveryStats;
import cc.fascinated.prism.client.lifecycle.ActivitySource;
import cc.fascinated.prism.client.lifecycle.ActorLifecycle;
import cc.fascinated.prism.client.lifecycle.LifecycleOptions;
import cc.fascinated.prism.minecraft.command.PrismCommands;
import cc.fascinated.prism.minecraft.config.PaperConfig;
import cc.fascinated.prism.minecraft.destination.PrismDestination;
import cc.fascinated.prism.minecraft.entry.EntryJoin;
import cc.fascinated.prism.minecraft.lifecycle.BackendLifecycle;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.platform.PluginLog;
import cc.fascinated.prism.minecraft.platform.PluginPlatform;
import cc.fascinated.prism.minecraft.platform.PluginScheduler;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * Shared fakes for the runtime, command and notifier tests: a runtime wired to in-memory pieces, with every
 * connection it opens recorded.
 */
public final class PluginHarness {

	public static final String SERVER_ID = "0190f2a4-7c1e-7d2a-8b3c-4d5e6f708192";
	public static final String API_KEY = "secret-key-value";
	public static final String PLAYER_NAME = "Prefix_PlayerOne";
	public static final String CLIENT_ADDRESS = "203.0.113.77";
	private static final int PROTOCOL_VERSION = 767;
	private static final String ID_COMMENT = "# Leave this ID alone. Do not copy it to another server. Delete this line to get a new ID.";

	public final List<FakeDestination> destinations = new ArrayList<>();
	public final ManualScheduler scheduler = new ManualScheduler();
	public final RecordingLog log = new RecordingLog();
	public final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
	public ConnectionState nextState = ConnectionState.OK;
	public Function<ServerRegistration, ServerRegistrationResult> nextResponder = FakeDestination::accepted;
	public MemoryConfigStore configFile;
	public PluginRuntime<PaperConfig> runtime;
	/** When set, opening a connection throws this, so a reload that has to open one fails. */
	public RuntimeException openFailure;

	/**
	 * Writes the config file with the given text and enables a new runtime on it.
	 *
	 * @param text the config.yml content
	 */
	public void start(String text) {
		configFile = new MemoryConfigStore(text);
		runtime = new PluginRuntime<>(platform());
		runtime.enable();
	}

	/**
	 * Makes the next connections refuse registration with the given state.
	 *
	 * @param state the state the connection reports
	 */
	public void failNextRegistrationsWith(ConnectionState state) {
		nextState = state;
		nextResponder = FakeDestination::failed;
	}

	/**
	 * Makes the next connections be rejected by Prism with the given state.
	 *
	 * @param state the state the connection reports
	 */
	public void rejectNextRegistrationsWith(ConnectionState state) {
		nextState = state;
		nextResponder = FakeDestination::rejected;
	}

	/**
	 * Returns the platform pieces wired to this harness. It runs the Paper root, which declares every shared key.
	 *
	 * @return the platform
	 */
	public PluginPlatform<PaperConfig> platform() {
		return new PluginPlatform<>(
			PaperConfig.class,
			configFile,
			scheduler,
			(config) -> {
				if (openFailure != null) {
					throw openFailure;
				}
				FakeDestination destination = new FakeDestination(config, nextState, nextResponder);
				destinations.add(destination);
				return destination;
			},
			(destination, config) -> new BackendLifecycle(destination, config.sessions(), (actor) -> Map.of()),
			log,
			clock,
			() -> PluginActivity.NONE,
			"Paper",
			"1.21.11",
			"0.1.0",
			"prism"
		);
	}

	/**
	 * Returns the connection opened most recently.
	 *
	 * @return the last destination
	 */
	public FakeDestination last() {
		return destinations.get(destinations.size() - 1);
	}

	/**
	 * Returns the connections that are still open.
	 *
	 * @return the destinations that were not closed
	 */
	public List<FakeDestination> open() {
		return destinations.stream().filter((destination) -> !destination.closed).toList();
	}

	/**
	 * Builds an accepted proxy join for one player.
	 *
	 * @param connectionId the connection to report
	 * @param clientAddress the player's address, or null when none is sent
	 * @return the join
	 */
	public static EntryJoin proxyJoin(UUID connectionId, String clientAddress) {
		return new EntryJoin(
			connectionId,
			UUID.fromString("3f1c2b4a-1234-7abc-8def-0123456789ab"),
			PLAYER_NAME,
			EntryJoin.Layer.PROXY,
			60_000L,
			"lobby",
			"Example.com.",
			"java",
			clientAddress == null ? null : new ClientIp(clientAddress),
			OptionalInt.of(PROTOCOL_VERSION),
			"vanilla"
		);
	}

	/**
	 * Returns a valid config.yml with the test key.
	 *
	 * @param serverName the name shown in Prism
	 * @param serverId the installation's ID
	 * @return the file content
	 */
	public static String configText(String serverName, String serverId) {
		return configText(serverName, serverId, API_KEY);
	}

	/**
	 * Returns a config.yml with the given key.
	 *
	 * @param serverName the name shown in Prism
	 * @param serverId the installation's ID
	 * @param apiKey the secret key, written as is
	 * @return the file content
	 */
	public static String configText(String serverName, String serverId, String apiKey) {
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
			""".formatted(apiKey, serverName, ID_COMMENT, serverId);
	}

	/**
	 * A connection that records what it was asked to do.
	 */
	public static final class FakeDestination implements PrismDestination {

		public final PaperConfig config;
		public final List<ServerRegistration> registrations = new ArrayList<>();
		public final List<Point> points = new ArrayList<>();
		public final List<Point> traitPoints = new ArrayList<>();
		public final List<ClientIp> clientIps = new ArrayList<>();
		public Function<ServerRegistration, ServerRegistrationResult> responder;
		public Instant lastSuccessAt;
		public boolean closed;
		private final ConnectionState state;

		public FakeDestination(PaperConfig config, ConnectionState state, Function<ServerRegistration, ServerRegistrationResult> responder) {
			this.config = config;
			this.state = state;
			this.responder = responder;
		}

		public static ServerRegistrationResult accepted(ServerRegistration registration) {
			return new ServerRegistrationResult.Registered(registration.identity(), Instant.parse("2026-01-01T00:00:00Z"));
		}

		public static ServerRegistrationResult failed(ServerRegistration registration) {
			return new ServerRegistrationResult.Failed(registration.identity(),
				new DeliveryError(PrismError.Reason.RETRIES_EXHAUSTED, 0, "no answer", Instant.now()), null, null);
		}

		public static ServerRegistrationResult rejected(ServerRegistration registration) {
			return new ServerRegistrationResult.Failed(registration.identity(),
				new DeliveryError(PrismError.Reason.REGISTRATION_REJECTED, 409, "conflict", Instant.now()),
				"version_conflict", "The server changed since it was read.");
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
		public ConnectionHealth health() {
			ConnectionState reported = registrations.isEmpty() ? ConnectionState.CONNECTING : state;
			return new ConnectionHealth(reported, null, lastSuccessAt, null, null);
		}

		@Override
		public DeliveryStats deliveryStats() {
			DeliveryCounts none = new DeliveryCounts(0, 0);
			return new DeliveryStats(none, none, none, none, none, none, none, 0,
				lastSuccessAt, null, null, "v1");
		}

		@Override
		public CompletableFuture<Void> closeAsync() {
			closed = true;
			return CompletableFuture.completedFuture(null);
		}

		@Override
		public ActorLifecycle lifecycle(LifecycleOptions options, ActivitySource activitySource) {
			return new ActorLifecycle((point, clientIp) -> points.add(point), options, activitySource, System::nanoTime);
		}

		@Override
		public boolean traits(Actor actor, Map<String, Object> traits) {
			return traitPoints.add(new Point("prism.actor_traits", null, traits, actor));
		}
	}

	/**
	 * A scheduler whose timer is fired by hand. Background tasks run on their own threads, and {@link #drainAsync()}
	 * waits for them.
	 */
	public static final class ManualScheduler implements PluginScheduler {

		public final List<Runnable> tasks = new ArrayList<>();
		public final List<Thread> asyncThreads = new CopyOnWriteArrayList<>();
		public int scheduleCount;
		public boolean cancelled;

		@Override
		public Runnable scheduleRepeating(Duration interval, Runnable task) {
			scheduleCount++;
			tasks.add(task);
			return () -> cancelled = true;
		}

		@Override
		public void runAsync(Runnable task) {
			Thread thread = new Thread(task);
			asyncThreads.add(thread);
			thread.start();
		}

		/**
		 * Runs every scheduled task once, as one interval passing would.
		 */
		public void fire() {
			for (Runnable task : List.copyOf(tasks)) {
				task.run();
			}
		}

		/**
		 * Waits until every background task started so far has finished.
		 *
		 * @throws InterruptedException when the waiting thread is interrupted
		 */
		public void drainAsync() throws InterruptedException {
			for (Thread thread : List.copyOf(asyncThreads)) {
				thread.join();
			}
		}
	}

	/** A console that keeps every line. */
	public static final class RecordingLog implements PluginLog {

		public final List<String> infos = new CopyOnWriteArrayList<>();
		public final List<String> warnings = new CopyOnWriteArrayList<>();

		@Override
		public void info(String message) {
			infos.add(message);
		}

		@Override
		public void warn(String message) {
			warnings.add(message);
		}

		/**
		 * Returns every line written, informational or warning.
		 *
		 * @return all lines in write order
		 */
		public List<String> all() {
			List<String> lines = new ArrayList<>(infos);
			lines.addAll(warnings);
			return lines;
		}
	}

	/** A sender that keeps every reply it receives. */
	public static final class RecordingSender implements PrismCommands.Sender {

		public final boolean console;
		public final Set<String> permissions;
		public final List<String> replies = new CopyOnWriteArrayList<>();

		/**
		 * Creates a sender.
		 *
		 * @param console whether this sender is the console
		 * @param permissions the permissions this sender holds
		 */
		public RecordingSender(boolean console, Set<String> permissions) {
			this.console = console;
			this.permissions = permissions;
		}

		/**
		 * Creates a player with no permissions.
		 *
		 * @return the sender
		 */
		public static RecordingSender player() {
			return new RecordingSender(false, Set.of());
		}

		/**
		 * Creates a player holding the admin permission.
		 *
		 * @return the sender
		 */
		public static RecordingSender admin() {
			return new RecordingSender(false, Set.of(PrismCommands.ADMIN_PERMISSION));
		}

		@Override
		public boolean isConsole() {
			return console;
		}

		public boolean hasPermission(String permission) {
			return permissions.contains(permission);
		}

		@Override
		public void reply(Component message) {
			replies.add(PlainTextComponentSerializer.plainText().serialize(message));
		}
	}

	/** A clock that moves only when a test advances it. */
	public static final class MutableClock extends Clock {

		private Instant now;

		/**
		 * Creates the clock.
		 *
		 * @param start the time it starts at
		 */
		public MutableClock(Instant start) {
			this.now = start;
		}

		/**
		 * Moves the clock forward.
		 *
		 * @param amount how far to move
		 */
		public void advance(Duration amount) {
			now = now.plus(amount);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}
}
