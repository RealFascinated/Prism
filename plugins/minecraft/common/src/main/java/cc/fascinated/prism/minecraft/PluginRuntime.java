package cc.fascinated.prism.minecraft;

import cc.fascinated.prism.client.ServerRegistration;
import cc.fascinated.prism.client.ServerRegistrationResult;
import cc.fascinated.prism.client.delivery.ConnectionState;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Keeps one installation registered with Prism and decides whether its events are exported. Registration runs on
 * enable, on reload (which covers a rename) and every five minutes, so a corrected key or a restored project resumes
 * exports without a restart. Exports stay off until a registration succeeds and while the last one failed.
 */
public final class PluginRuntime {

	/** How often a running server registers again. */
	static final Duration REGISTRATION_INTERVAL = Duration.ofMinutes(5);

	private static final String SETTING_URL = "prism.url";
	private static final String SETTING_API_KEY = "prism.api-key";

	private final PluginPlatform platform;
	private final EntryReporter entryReporter = new EntryReporter();

	private List<PluginFault> configFaults = List.of();
	private PluginConfig activeConfig;
	private PrismDestination destination;
	private Instant lastRegisteredAt;
	private PluginFault registrationFault;
	private PluginFault lastFault;
	private Runnable cancelTimer;

	/**
	 * Creates the runtime. Nothing happens until {@link #enable()}.
	 *
	 * @param platform the platform pieces supplied by the adapter
	 */
	public PluginRuntime(PluginPlatform platform) {
		this.platform = platform;
	}

	/**
	 * Starts the registration timer and loads the configuration.
	 */
	public synchronized void enable() {
		if (cancelTimer == null) {
			cancelTimer = platform.scheduler().scheduleRepeating(REGISTRATION_INTERVAL, this::onTimer);
		}
		reload();
	}

	/**
	 * Loads the configuration again and registers. A changed URL, key or ID opens a new connection and closes the old
	 * one; any other change, such as a new name, keeps the connection and only registers again. Invalid settings close
	 * the connection so nothing is sent until they are fixed.
	 */
	public synchronized void reload() {
		PluginConfigLoad load = PluginConfigLoader.load(platform.configFile());
		configFaults = load.faults();
		PluginConfig config = load.config();
		if (config == null) {
			activeConfig = null;
			closeDestination();
			return;
		}
		if (destination == null || !sameConnection(activeConfig, config)) {
			closeDestination();
			destination = platform.destinationFactory().apply(config);
		}
		activeConfig = config;
		register();
	}

	/**
	 * Stops the timer and closes the connection.
	 */
	public synchronized void disable() {
		if (cancelTimer != null) {
			cancelTimer.run();
			cancelTimer = null;
		}
		activeConfig = null;
		closeDestination();
	}

	/**
	 * Returns what the admin should see about delivery right now.
	 *
	 * @return the current status
	 */
	public synchronized PluginStatus status() {
		List<PluginFault> faults = new ArrayList<>(configFaults);
		if (registrationFault != null) {
			faults.add(registrationFault);
		}
		return new PluginStatus(exportsEnabled(), List.copyOf(faults), lastRegisteredAt, lastFault);
	}

	/**
	 * Queues an accepted player entry. Dropped while exports are off.
	 *
	 * @param join the accepted connection
	 * @return true when the entry was queued
	 */
	public synchronized boolean reportJoin(EntryJoin join) {
		if (!exportsEnabled()) {
			return false;
		}
		return entryReporter.report(destination, activeConfig.geoEnabled(), join);
	}

	/**
	 * Forgets a closed connection so its entry-reporting record does not grow without limit.
	 *
	 * @param connectionId the connection that closed
	 */
	public synchronized void connectionClosed(UUID connectionId) {
		entryReporter.forgetConnection(connectionId);
	}

	private boolean exportsEnabled() {
		return destination != null && lastRegisteredAt != null && registrationFault == null;
	}

	private void onTimer() {
		synchronized (this) {
			if (activeConfig != null) {
				register();
			}
		}
	}

	private void register() {
		PrismDestination target = destination;
		ServerRegistration registration = new ServerRegistration(
			activeConfig.identity(),
			activeConfig.serverName(),
			platform.software(),
			platform.pluginVersion(),
			platform.gameVersion()
		);
		target.registerServer(registration).thenAccept((result) -> onRegistration(target, result));
	}

	private synchronized void onRegistration(PrismDestination source, ServerRegistrationResult result) {
		if (source != destination) {
			return;
		}
		if (result instanceof ServerRegistrationResult.Registered registered) {
			if (registrationFault != null) {
				platform.log().info("Prism registration restored.");
			}
			lastRegisteredAt = registered.registeredAt();
			registrationFault = null;
			return;
		}
		PluginFault fault = faultFor(source.connectionState());
		if (!fault.equals(registrationFault)) {
			platform.log().warn("Prism registration failed: " + fault.detail());
		}
		registrationFault = fault;
		lastFault = fault;
	}

	private void closeDestination() {
		if (destination != null) {
			destination.closeAsync();
			destination = null;
		}
		lastRegisteredAt = null;
		registrationFault = null;
	}

	private static boolean sameConnection(PluginConfig previous, PluginConfig next) {
		return previous != null
			&& previous.prismUrl().equals(next.prismUrl())
			&& previous.apiKey().equals(next.apiKey())
			&& previous.identity().equals(next.identity());
	}

	private static PluginFault faultFor(ConnectionState state) {
		return switch (state) {
			case UNAUTHORIZED -> new PluginFault(PluginFault.Kind.UNAUTHORIZED, SETTING_API_KEY, "Prism refused the secret key. Check the secret key.");
			case PROJECT_ARCHIVED -> new PluginFault(PluginFault.Kind.PROJECT_ARCHIVED, null, "The project is archived, so it accepts no data.");
			case INVALID_URL -> new PluginFault(PluginFault.Kind.INVALID_URL, SETTING_URL, "The Prism API address does not lead to a Prism API. Check the URL.");
			case UNREACHABLE -> new PluginFault(PluginFault.Kind.UNREACHABLE, SETTING_URL, "Prism could not be reached. Check the URL and the connection.");
			case TEMPORARILY_UNAVAILABLE -> new PluginFault(PluginFault.Kind.TEMPORARILY_UNAVAILABLE, null, "Prism is busy or failing. Registration is retried.");
			default -> new PluginFault(PluginFault.Kind.REJECTED, null, "Prism refused the server registration. Check that no other server uses this server ID.");
		};
	}
}
