package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.ServerRegistration;
import cc.fascinated.prism.client.ServerRegistrationResult;
import cc.fascinated.prism.client.delivery.ConnectionHealth;
import cc.fascinated.prism.client.delivery.ConnectionState;
import cc.fascinated.prism.client.delivery.DeliveryStats;
import cc.fascinated.prism.client.ServerIdentity;
import cc.fascinated.prism.minecraft.config.ConfigLoad;
import cc.fascinated.prism.minecraft.config.ConfigRoot;
import cc.fascinated.prism.minecraft.config.ConfigSections;
import cc.fascinated.prism.minecraft.config.PluginConfigEngine;
import cc.fascinated.prism.minecraft.destination.PrismDestination;
import cc.fascinated.prism.minecraft.entry.EntryJoin;
import cc.fascinated.prism.minecraft.entry.EntryReporter;
import cc.fascinated.prism.minecraft.notice.AdminNotifier;
import cc.fascinated.prism.minecraft.platform.PluginPlatform;
import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.status.PluginStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;

/**
 * Keeps one installation registered with Prism and decides whether its events are exported. Registration runs on
 * enable, on reload (which covers a rename) and every five minutes, so a corrected key or a restored project resumes
 * exports without a restart. Exports stay off until a registration succeeds and while the last one failed.
 */
public final class PluginRuntime<T extends ConfigRoot> {

	/** How often a running server registers again and repeats an unchanged admin notice. */
	static final Duration REGISTRATION_INTERVAL = Duration.ofMinutes(5);
	public static final Duration HEARTBEAT_INTERVAL = Duration.ofSeconds(30);

	/**
	 * How long a closing connection may keep sending queued items. The client's own close timeout is shorter, so this
	 * only fires when the client itself is stuck.
	 */
	static final Duration CLOSE_DEADLINE = Duration.ofSeconds(15);

	/** How long a link waits for Prism to answer the registration before it reports that Prism did not answer. */
	static final Duration LINK_TIMEOUT = Duration.ofSeconds(30);

	private static final String SETTING_URL = "prism.url";
	private static final String SETTING_API_KEY = "prism.api-key";
	private static final String DISCONNECTED_REASON = "disconnected";
	private static final String SERVER_DELETED_NOTICE =
		"This server was deleted in Prism. Remove its server ID line from the config to add it again as a new server.";

	private final PluginPlatform<T> platform;
	private final AdminNotifier adminNotifier;

	/**
	 * Kept for the runtime's whole life, not per connection: an entry is reported once per player connection even across
	 * a reload to a new destination, so no entry is ever sent a second time.
	 */
	private final EntryReporter entryReporter = new EntryReporter();

	private List<PluginFault> configFaults = List.of();
	private PluginFault setupNotice;
	private ServerRegistration.Proxy proxyLink;
	private T activeConfig;
	private volatile PrismDestination destination;
	private BackendLifecycle backendLifecycle;
	private ProxyLifecycle proxyLifecycle;
	private boolean disabled;
	private Instant lastRegisteredAt;
	private PluginFault registrationFault;
	private PluginFault lastFault;
	private long abandonedItems;
	private Runnable cancelTimer;
	private String readyUpdateVersion;

	/**
	 * Creates the runtime. Nothing happens until {@link #enable()}.
	 *
	 * @param platform the platform pieces supplied by the adapter
	 */
	public PluginRuntime(PluginPlatform<T> platform) {
		this.platform = platform;
		this.adminNotifier = new AdminNotifier(platform.log(), platform.clock(), platform.commandName());
	}

	/**
	 * Starts the registration timer, which is started at most once, and loads the configuration.
	 */
	public synchronized void enable() {
		disabled = false;
		if (cancelTimer == null) {
			cancelTimer = platform.scheduler().scheduleRepeating(REGISTRATION_INTERVAL, this::onTimer);
		}
		reload();
	}

	/**
	 * Loads the configuration again and registers. A changed URL, key, ID or collector setting opens a new connection and
	 * closes the old one; any other change, such as a new name, keeps the connection and only registers again. Invalid
	 * settings close the connection so nothing is sent until they are fixed.
	 *
	 * <p>Player sessions carry on across a new connection without a quit or a join. After a key rotation the project's
	 * open sessions therefore continue. After a move to another project, the old one ends them as idle at their last
	 * event and the new one starts them at their next heartbeat, so neither records something that did not happen.
	 */
	public synchronized void reload() {
		applyConfig();
	}

	/**
	 * Loads the config, switches connections when the URL, key or ID changed, and registers. Shared by reload and link,
	 * so a link applies the config exactly as a reload does.
	 *
	 * @return the registration started, which completes with the answer; its value is null when no registration was
	 * attempted because the config is invalid, the runtime is disabled or the server ID was deleted
	 */
	private synchronized CompletableFuture<ServerRegistrationResult> applyConfig() {
		if (disabled) {
			return CompletableFuture.completedFuture(null);
		}
		ConfigLoad<T> load = PluginConfigEngine.load(platform.rootType(), platform.configStore(), platform.log());
		configFaults = load.faults();
		T config = load.root();
		if (config == null) {
			activeConfig = null;
			closeDestination();
			adminNotifier.observe(status());
			return CompletableFuture.completedFuture(null);
		}
		if (destination == null || !sameConnection(activeConfig, config)) {
			closeDestination();
			destination = platform.destinationFactory().apply(config);
			resendTraits();
		}
		activeConfig = config;
		CompletableFuture<ServerRegistrationResult> registration = register();
		adminNotifier.observe(status());
		return registration;
	}

	/**
	 * Saves a secret key to the config, then applies the config as a reload does and waits for Prism's answer to the
	 * registration. The key stays saved when Prism refuses it, so the admin can fix the URL or the key in place. Runs off
	 * the server's main thread, and the wait is bounded by {@link #LINK_TIMEOUT}.
	 *
	 * @param apiKey the secret key, already checked by {@code SecretKeyFormat}
	 * @return completes with what happened: whether the key was saved, and the problem when Prism did not accept the server
	 */
	public CompletableFuture<LinkResult> linkAsync(String apiKey) {
		CompletableFuture<LinkResult> linked = new CompletableFuture<>();
		platform.scheduler().runAsync(() -> {
			try {
				startLink(apiKey, linked);
			} catch (RuntimeException failure) {
				linked.completeExceptionally(failure);
			}
		});
		return linked;
	}

	private synchronized void startLink(String apiKey, CompletableFuture<LinkResult> linked) {
		if (disabled) {
			linked.complete(new LinkResult(false, new PluginFault(PluginFault.Kind.SETUP, null, "Prism is shutting down.")));
			return;
		}
		List<PluginFault> saveFaults = PluginConfigEngine.setSetting(platform.rootType(), platform.configStore(), platform.log(),
			apiKey, "prism", "api-key");
		if (!saveFaults.isEmpty()) {
			linked.complete(new LinkResult(false, saveFaults.getFirst()));
			return;
		}
		applyConfig()
			.orTimeout(LINK_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
			.handle((result, failure) -> linkOutcome(result, failure))
			.thenAccept(linked::complete);
	}

	private synchronized LinkResult linkOutcome(ServerRegistrationResult result, Throwable failure) {
		if (failure != null) {
			return new LinkResult(true, new PluginFault(PluginFault.Kind.UNREACHABLE, SETTING_URL,
				"Prism did not answer in time. Check the URL and the connection, then run the command again."));
		}
		if (result instanceof ServerRegistrationResult.Registered) {
			return new LinkResult(true, null);
		}
		if (result instanceof ServerRegistrationResult.Failed) {
			return new LinkResult(true, registrationFault);
		}
		if (serverDeleted()) {
			return new LinkResult(true, new PluginFault(PluginFault.Kind.SERVER_DELETED, null, SERVER_DELETED_NOTICE));
		}
		return new LinkResult(true, configFaults.getFirst());
	}

	/**
	 * Reloads the configuration off the server's main thread. The returned future completes with the status after the
	 * reload, so the caller can reply to the sender with it.
	 *
	 * @return the status after the reload, completed on the background thread
	 */
	public CompletableFuture<PluginStatus> reloadAsync() {
		CompletableFuture<PluginStatus> reloaded = new CompletableFuture<>();
		platform.scheduler().runAsync(() -> {
			try {
				reload();
				reloaded.complete(status());
			} catch (RuntimeException failure) {
				reloaded.completeExceptionally(failure);
			}
		});
		return reloaded;
	}

	/**
	 * Stops the timer and closes the connection. Players still joined are quit first with the reason for the platform's
	 * shutdown.
	 *
	 * @return completes when the current destination finishes closing
	 */
	public synchronized CompletableFuture<Void> disable() {
		disabled = true;
		if (cancelTimer != null) {
			cancelTimer.run();
			cancelTimer = null;
		}
		if (backendLifecycle != null) {
			backendLifecycle.quitAll(DISCONNECTED_REASON);
			backendLifecycle.close();
			backendLifecycle = null;
		}
		if (proxyLifecycle != null) {
			proxyLifecycle.shutdown();
			proxyLifecycle = null;
		}
		activeConfig = null;
		return closeDestination();
	}

	/**
	 * Shows a problem an adapter found in its own setup, such as a missing proxy reporter. It joins the configuration
	 * faults in the status and admin notices, and is cleared with {@code null}.
	 *
	 * @param notice the problem, or null to clear it
	 */
	public synchronized void setSetupNotice(PluginFault notice) {
		setupNotice = notice;
		adminNotifier.observe(status());
	}

	/**
	 * Records the trusted proxy link this backend reports and registers again right away when it changes, so a link
	 * that arrives after startup reaches Prism without waiting for the next timer. The link stays on later
	 * registrations until it changes or is cleared.
	 *
	 * @param link the proxy link, or null to clear it
	 */
	public synchronized void setProxyLink(ServerRegistration.Proxy link) {
		if (Objects.equals(proxyLink, link)) {
			return;
		}
		proxyLink = link;
		if (activeConfig != null && !disabled) {
			register();
			adminNotifier.observe(status());
		}
	}

	/**
	 * Records a downloaded update that applies on the next restart. Admins hear about it once, when it is recorded.
	 *
	 * @param version the version that was downloaded and verified
	 */
	public synchronized void reportUpdateReady(String version) {
		readyUpdateVersion = version;
		adminNotifier.observe(status());
	}

	/**
	 * Shows a joining admin the one problem that needs action, if any.
	 *
	 * @param hasAdminPermission whether the joining player holds the admin permission
	 * @param reply delivers the notice to the player
	 */
	public synchronized void notifyAdminJoin(boolean hasAdminPermission, Consumer<Component> reply) {
		if (hasAdminPermission) {
			adminNotifier.joinMessage(status()).ifPresent(reply);
		}
	}

	/**
	 * Returns what the admin should see about delivery right now.
	 *
	 * @return the current status
	 */
	public synchronized PluginStatus status() {
		List<PluginFault> faults = new ArrayList<>(configFaults);
		if (setupNotice != null) {
			faults.add(setupNotice);
		}
		if (registrationFault != null) {
			faults.add(registrationFault);
		}
		ConnectionHealth health = destination == null ? null : destination.health();
		DeliveryStats delivery = destination == null ? null : destination.deliveryStats();
		return new PluginStatus(
			exportsEnabled(),
			List.copyOf(faults),
			lastRegisteredAt,
			lastFault,
			activeConfig == null ? null : activeConfig.server().name,
			platform.software(),
			platform.pluginVersion(),
			readyUpdateVersion,
			health,
			delivery,
			abandonedItems,
			platform.activity().get()
		);
	}

	/**
	 * Queues an accepted player entry. Dropped while exports are off, which includes every join before the first
	 * registration succeeds: joins are not buffered until then.
	 *
	 * @param join the accepted connection
	 * @return true when the entry was queued
	 */
	public synchronized boolean reportJoin(EntryJoin join) {
		if (!exportsEnabled()) {
			return false;
		}
		return entryReporter.report(destination, activeConfig.geo().enabled, join);
	}

	public synchronized boolean geoEnabled() {
		return activeConfig != null && activeConfig.geo().enabled;
	}

	public synchronized UUID serverId() {
		return activeConfig == null ? null : UUID.fromString(activeConfig.server().id);
	}

	public synchronized void reportProxyJoin(EntryJoin join) {
		if (!exportsEnabled()) {
			return;
		}
		if (proxyLifecycle == null) {
			proxyLifecycle = new ProxyLifecycle(() -> destination, activeConfig.sessions().rejoinGrace);
		}
		proxyLifecycle.join(entryReporter, activeConfig.geo().enabled, join);
	}

	public synchronized void reportProxySwitch(UUID playerUuid, UUID connectionId, String playerName, String fromServer, String toServer) {
		if (proxyLifecycle != null) {
			proxyLifecycle.switchServer(playerUuid, connectionId, playerName, fromServer, toServer);
		}
	}

	public synchronized void reportProxyQuit(UUID playerUuid, UUID connectionId, String reason) {
		if (proxyLifecycle != null) {
			proxyLifecycle.quit(playerUuid, connectionId, reason);
		}
		entryReporter.forgetConnection(connectionId);
	}

	/**
	 * Returns the config the server runs with, typed by the platform's root.
	 *
	 * @return the validated config, or null while no valid configuration is open
	 */
	public synchronized T config() {
		return activeConfig;
	}

	/**
	 * Returns the backend player lifecycle, creating it on the first use with an open connection. It lasts until
	 * {@link #disable()} and sends through whichever connection is current, so it keeps tracking players who quit while
	 * the settings are invalid. Its events are sent even while registration fails, so a quit always follows its join.
	 *
	 * @return the lifecycle, or null before a valid configuration was first opened or when the platform has none
	 */
	public synchronized BackendLifecycle backendLifecycle() {
		if (backendLifecycle == null && destination != null && platform.backendLifecycleFactory() != null) {
			backendLifecycle = platform.backendLifecycleFactory().apply(() -> destination, activeConfig);
		}
		return backendLifecycle;
	}


	/**
	 * Queues a backend point that is not part of a player lifecycle, such as {@code player.death}. Dropped while exports
	 * are off, including before the first registration succeeds.
	 *
	 * @param point the point to record
	 * @return true when the point was queued
	 */
	public synchronized boolean reportBackendPoint(Point point) {
		if (!exportsEnabled()) {
			return false;
		}
		return destination.queuePoint(point);
	}

	/**
	 * Returns how many players are joined on this server right now.
	 *
	 * @return the joined player count, zero before a lifecycle exists
	 */
	public synchronized int trackedPlayers() {
		return backendLifecycle == null ? 0 : backendLifecycle.joinedCount();
	}

	/**
	 * Forgets a closed connection so its entry record does not grow without limit.
	 *
	 * @param connectionId the connection that closed
	 */
	public synchronized void connectionClosed(UUID connectionId) {
		entryReporter.forgetConnection(connectionId);
	}

	/**
	 * Whether registration succeeded and the last one did not fail, so events are exported.
	 *
	 * @return true while exports are on
	 */
	public synchronized boolean exportsEnabled() {
		return destination != null && lastRegisteredAt != null && registrationFault == null;
	}

	private synchronized void onTimer() {
		if (activeConfig != null) {
			register();
		}
		adminNotifier.observe(status());
	}

	private CompletableFuture<ServerRegistrationResult> register() {
		if (serverDeleted()) {
			return CompletableFuture.completedFuture(null);
		}
		PrismDestination target = destination;
		ServerRegistration registration = new ServerRegistration(
			new ServerIdentity(UUID.fromString(activeConfig.server().id)),
			activeConfig.server().name,
			platform.software(),
			platform.pluginVersion(),
			platform.gameVersion(),
			proxyLink
		);
		return target.registerServer(registration).thenApply((result) -> {
			onRegistration(target, result);
			return result;
		});
	}

	private synchronized void onRegistration(PrismDestination source, ServerRegistrationResult result) {
		if (source != destination) {
			return;
		}
		if (result instanceof ServerRegistrationResult.Registered registered) {
			lastRegisteredAt = registered.registeredAt();
			registrationFault = null;
		} else if (result instanceof ServerRegistrationResult.Failed failed) {
			PluginFault fault = faultFor(source.health().state(), failed);
			registrationFault = fault;
			lastFault = fault;
		}
		adminNotifier.observe(status());
	}

	/**
	 * Whether Prism deleted this server ID. A deleted ID is never registered again by this plugin, so it stays out of
	 * every timer and reload until the admin removes the ID line.
	 *
	 * @return true while the open connection reports the deleted state
	 */
	private boolean serverDeleted() {
		return destination != null && destination.health().state() == ConnectionState.SERVER_DELETED;
	}

	private void resendTraits() {
		if (backendLifecycle != null) {
			backendLifecycle.resendTraits();
		}
		if (proxyLifecycle != null) {
			proxyLifecycle.resendTraits();
		}
	}

	private CompletableFuture<Void> closeDestination() {
		PrismDestination retired = destination;
		destination = null;
		lastRegisteredAt = null;
		registrationFault = null;
		return retired == null ? CompletableFuture.completedFuture(null) : retire(retired);
	}

	/**
	 * Closes a connection in the background, so the server thread never waits for its queue to drain. Items still
	 * queued when it closes are counted as abandoned; the count is read from the connection's own drop counter.
	 *
	 * @param retired the connection to close
	 * @return completes when the destination closes or the close deadline expires
	 */
	private CompletableFuture<Void> retire(PrismDestination retired) {
		long droppedBefore = retired.deliveryStats().dropped().total();
		return retired.closeAsync()
			.orTimeout(CLOSE_DEADLINE.toMillis(), TimeUnit.MILLISECONDS)
			.handle((ignored, failure) -> {
				onRetired(retired, droppedBefore, failure);
				return null;
			});
	}

	private synchronized void onRetired(PrismDestination retired, long droppedBefore, Throwable failure) {
		if (failure != null) {
			platform.log().warn("A Prism connection did not finish sending within " + CLOSE_DEADLINE.toSeconds() + " seconds and was abandoned.");
			return;
		}
		long abandoned = retired.deliveryStats().dropped().total() - droppedBefore;
		if (abandoned > 0) {
			abandonedItems += abandoned;
			platform.log().info(abandoned + " queued items were not sent when the Prism connection changed.");
		}
	}

	private static boolean sameConnection(ConfigRoot previous, ConfigRoot next) {
		return previous != null
			&& previous.prism().url.equals(next.prism().url)
			&& previous.prism().apiKey.equals(next.prism().apiKey)
			&& previous.server().id.equals(next.server().id)
			&& ConfigSections.sameValues(previous.collectors(), next.collectors());
	}

	/**
	 * Maps a refused registration to its fault. A connection state that names a cause (key, URL, outage, deleted ID)
	 * wins; otherwise the backend's problem code decides the message.
	 *
	 * @param state the connection state after the refusal
	 * @param failed the refused registration
	 * @return the fault to report
	 */
	private static PluginFault faultFor(ConnectionState state, ServerRegistrationResult.Failed failed) {
		return switch (state) {
			case UNAUTHORIZED -> new PluginFault(PluginFault.Kind.UNAUTHORIZED, SETTING_API_KEY, "Prism refused the secret key. Check the secret key.");
			case PROJECT_ARCHIVED -> new PluginFault(PluginFault.Kind.PROJECT_ARCHIVED, null, "The project is archived, so it accepts no data.");
			case INVALID_URL -> new PluginFault(PluginFault.Kind.INVALID_URL, SETTING_URL, "The Prism API address does not lead to a Prism API. Check the URL.");
			case UNREACHABLE -> new PluginFault(PluginFault.Kind.UNREACHABLE, SETTING_URL, "Prism could not be reached. Check the URL and the connection.");
			case TEMPORARILY_UNAVAILABLE -> new PluginFault(PluginFault.Kind.TEMPORARILY_UNAVAILABLE, null, "Prism is busy or failing. Registration is retried.");
			case SERVER_DELETED -> new PluginFault(PluginFault.Kind.SERVER_DELETED, null, SERVER_DELETED_NOTICE);
			case NOT_CONFIGURED, CONNECTING, OK -> RegistrationFaults.refusal(failed.problemCode(), failed.problemDetail(), failed.error().message());
		};
	}
}

