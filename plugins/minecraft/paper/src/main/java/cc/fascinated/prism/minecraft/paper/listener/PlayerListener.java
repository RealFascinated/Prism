package cc.fascinated.prism.minecraft.paper.listener;

import cc.fascinated.prism.client.Actor;
import cc.fascinated.prism.client.ClientIp;
import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.lifecycle.ActorLifecycle;
import cc.fascinated.prism.minecraft.command.PrismCommands;
import cc.fascinated.prism.minecraft.config.PaperConfig;
import cc.fascinated.prism.minecraft.entry.ClientBrand;
import cc.fascinated.prism.minecraft.entry.EntryAddress;
import cc.fascinated.prism.minecraft.entry.EntryJoin;
import cc.fascinated.prism.minecraft.entry.PlatformDetector;
import cc.fascinated.prism.minecraft.lifecycle.BackendLifecycle;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.paper.entry.EntryOwnership;
import cc.fascinated.prism.minecraft.paper.entry.PaperProtocolVersion;
import cc.fascinated.prism.minecraft.paper.PingCollector;
import cc.fascinated.prism.minecraft.paper.entry.ProxyLink;
import cc.fascinated.prism.minecraft.paper.scheduler.ServerTasks;
import java.net.InetSocketAddress;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Reports this server's player joins, quits and deaths, and the direct entry of a join that arrives without a proxy.
 * Each join and quit goes through the backend lifecycle, which measures the player's active time. A direct entry is
 * reported only when this server sends entries itself; joins behind a proxy are reported by the proxy.
 */
public final class PlayerListener implements Listener {

	private static final String ACTOR_KIND = "player";
	private static final String LAYER_KEY = "layer";
	private static final String LAYER_VALUE = "backend";

	private final PluginRuntime<PaperConfig> runtime;
	private final EntryOwnership entryOwnership;
	private final ProxyLink proxyLink;
	private final ServerTasks tasks;
	private final PlatformDetector platformDetector;
	private final PingCollector pingCollector;

	/** The entry connection of each joined player, so its record is forgotten when the player quits. */
	private final Map<UUID, UUID> connectionIds = new ConcurrentHashMap<>();

	/** Players whose kick was a timeout, because their quit only says they were kicked. */
	private final Set<UUID> timedOutPlayers = ConcurrentHashMap.newKeySet();

	/**
	 * Creates the listener.
	 *
	 * @param runtime queues entries, backend lifecycle events and admin notices
	 * @param entryOwnership supplies whether this server reports entries
	 * @param proxyLink sees each join so the proxy notice timer can start
	 * @param tasks delivers admin notices on the admin's thread
	 * @param platformDetector classifies entries owned by this server
	 * @param pingCollector forgets a quitting player's ping so their final heartbeat cannot carry it
	 */
	public PlayerListener(PluginRuntime<PaperConfig> runtime, EntryOwnership entryOwnership, ProxyLink proxyLink, ServerTasks tasks,
		PlatformDetector platformDetector, PingCollector pingCollector) {
		this.runtime = runtime;
		this.entryOwnership = entryOwnership;
		this.proxyLink = proxyLink;
		this.tasks = tasks;
		this.platformDetector = platformDetector;
		this.pingCollector = pingCollector;
	}

	/**
	 * Handles an accepted join: reports the direct entry and the backend join, starts the proxy notice timer and shows
	 * admins the notice.
	 *
	 * @param event the join
	 */
	@EventHandler
	public void onPlayerJoin(PlayerJoinEvent event) {
		Player player = event.getPlayer();
		proxyLink.onPlayerJoin();
		EntryOwnership.Decision decision = entryOwnership.decision();
		PaperConfig config = runtime.config();
		if (decision != null && decision.reportsDirectEntries() && config != null) {
			UUID connectionId = UUID.randomUUID();
			connectionIds.put(player.getUniqueId(), connectionId);
			runtime.reportJoin(directEntry(connectionId, player, decision, config.sessions.rejoinGrace.toMillis()));
		}
		reportBackendJoin(player);
		runtime.notifyAdmin(player.hasPermission(PrismCommands.ADMIN_PERMISSION),
			message -> tasks.runOnSenderThread(player, () -> player.sendMessage(message)));
	}

	/**
	 * Remembers a kick for timing out, such as an unanswered keepalive, so the quit that follows reports it as one. Runs
	 * last so a kick another plugin cancels is not remembered.
	 *
	 * @param event the kick
	 */
	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onPlayerKick(PlayerKickEvent event) {
		if (event.getCause() == PlayerKickEvent.Cause.TIMEOUT) {
			timedOutPlayers.add(event.getPlayer().getUniqueId());
		}
	}

	/**
	 * Sends {@code player.quit} with the reason the server gave, and forgets the player's entry connection.
	 *
	 * @param event the quit
	 */
	@EventHandler
	public void onPlayerQuit(PlayerQuitEvent event) {
		Player player = event.getPlayer();
		pingCollector.forget(player.getUniqueId());
		boolean timedOut = timedOutPlayers.remove(player.getUniqueId());
		UUID connectionId = connectionIds.remove(player.getUniqueId());
		if (connectionId != null) {
			runtime.connectionClosed(connectionId);
		}
		BackendLifecycle lifecycle = runtime.backendLifecycle();
		if (lifecycle != null) {
			lifecycle.quit(player.getUniqueId(), timedOut ? "timed_out" : quitReason(event.getReason()));
		}
	}

	/**
	 * Sends {@code player.death} with the world and the damage type, such as {@code minecraft:arrow}.
	 *
	 * @param event the death
	 */
	@EventHandler
	public void onPlayerDeath(PlayerDeathEvent event) {
		Player player = event.getPlayer();
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put(LAYER_KEY, LAYER_VALUE);
		properties.put(ActorLifecycle.PLAYER_UUID_KEY, player.getUniqueId().toString());
		properties.put("player_name", player.getName());
		properties.put("world", player.getWorld().getName());
		properties.put("damage_type", event.getDamageSource().getDamageType().getKey().toString());
		runtime.reportBackendPoint(new Point("player.death", null, properties, new Actor(ACTOR_KIND, player.getUniqueId().toString())));
	}

	/**
	 * Tracks the players already online when this plugin enables, so their quits are reported. Only the backend join is
	 * sent for them: the entry happened before this plugin started, so none is invented.
	 */
	public void reconcileOnlinePlayers() {
		for (Player player : Bukkit.getOnlinePlayers()) {
			reportBackendJoin(player);
		}
	}

	private void reportBackendJoin(Player player) {
		BackendLifecycle lifecycle = runtime.backendLifecycle();
		if (lifecycle == null) {
			return;
		}
		Map<String, Object> facts = Map.of(
			"world", player.getWorld().getName(),
			"game_version", Bukkit.getMinecraftVersion()
		);
		lifecycle.join(player.getUniqueId(), player.getName(), facts, facts);
	}

	/**
	 * Maps each Paper quit reason to the reason the events accept.
	 *
	 * @param reason Paper's reason for the quit
	 * @return kicked, timed_out, erroneous_state or disconnected
	 */
	private static String quitReason(PlayerQuitEvent.QuitReason reason) {
		return switch (reason) {
			case KICKED -> "kicked";
			case TIMED_OUT -> "timed_out";
			case ERRONEOUS_STATE -> "erroneous_state";
			case DISCONNECTED -> "disconnected";
		};
	}

	private EntryJoin directEntry(UUID connectionId, Player player, EntryOwnership.Decision decision, long rejoinGraceMillis) {
		InetSocketAddress virtualHost = player.getVirtualHost();
		String host = virtualHost == null ? null : virtualHost.getHostString();
		ClientIp clientAddress = decision.countryInput() ? EntryAddress.numericPeer(player.getAddress()) : null;
		UUID playerId = player.getUniqueId();
		return new EntryJoin(
			connectionId,
			playerId,
			player.getName(),
			EntryJoin.Layer.DIRECT,
			rejoinGraceMillis,
			null,
			host,
			platformDetector.detect(playerId),
			clientAddress,
			PaperProtocolVersion.of(player.getUniqueId()),
			ClientBrand.normalize(player.getClientBrandName())
		);
	}
}
