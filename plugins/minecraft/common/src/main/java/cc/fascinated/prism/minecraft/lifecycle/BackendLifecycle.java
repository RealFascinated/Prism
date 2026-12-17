package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.client.Actor;
import cc.fascinated.prism.client.lifecycle.ActorLifecycle;
import cc.fascinated.prism.client.lifecycle.IdleActivitySource;
import cc.fascinated.prism.client.lifecycle.LifecycleOptions;
import cc.fascinated.prism.minecraft.config.PaperSessionsSection;
import cc.fascinated.prism.minecraft.destination.PrismDestination;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Reports one backend's players: {@code player.join}, {@code player.heartbeat} and {@code player.quit} with the active
 * time measured by {@link IdleActivitySource}. It is built from one connection and the sessions settings it was
 * opened with, which stay fixed until the connection is rebuilt, because the lifecycle freezes them.
 */
public final class BackendLifecycle {

	private static final String LAYER_KEY = "layer";
	private static final String LAYER_VALUE = "backend";
	private static final String PLAYER_NAME_KEY = "player_name";
	private static final String ACTOR_KIND = "player";
	private static final String JOIN_EVENT = "player.join";
	private static final String HEARTBEAT_EVENT = "player.heartbeat";
	private static final String QUIT_EVENT = "player.quit";

	private final PrismDestination destination;
	private final IdleActivitySource activitySource;
	private final ActorLifecycle lifecycle;
	private final Set<UUID> joinedPlayers = ConcurrentHashMap.newKeySet();

	/**
	 * Opens the lifecycle on a connection. Its heartbeats start immediately.
	 *
	 * @param destination the connection the events go through
	 * @param sessions the timings and activity rules, frozen for this lifecycle
	 * @param heartbeatProperties the extra facts of each player's heartbeat, such as ping; see {@link LifecycleOptions#withHeartbeatProperties}
	 */
	public BackendLifecycle(PrismDestination destination, PaperSessionsSection sessions,
		Function<Actor, Map<String, Object>> heartbeatProperties) {
		this.destination = destination;
		this.activitySource = new IdleActivitySource(sessions.afkTimeout);
		LifecycleOptions options = new LifecycleOptions(
			JOIN_EVENT,
			HEARTBEAT_EVENT,
			QUIT_EVENT,
			Map.of(LAYER_KEY, LAYER_VALUE),
			PluginRuntime.HEARTBEAT_INTERVAL,
			sessions.rejoinGrace,
			false,
			heartbeatProperties
		);
		this.lifecycle = destination.lifecycle(options, activitySource);
	}

	/**
	 * Sends {@code player.join} and then the player's trait snapshot. The rejoin grace is written by the lifecycle, so
	 * callers pass only the join's own facts.
	 *
	 * @param playerUuid the player's UUID, which identifies the actor
	 * @param playerName the name exactly as the server reports it
	 * @param joinProperties facts about the join, such as the world and the server version
	 * @param traits the complete snapshot of the player's traits at this moment
	 * @return true when the join was queued, false when the player was already joined or the queue refused it
	 */
	public boolean join(UUID playerUuid, String playerName, Map<String, Object> joinProperties, Map<String, Object> traits) {
		Map<String, Object> properties = new LinkedHashMap<>(joinProperties);
		properties.put(PLAYER_NAME_KEY, playerName);
		Actor actor = actorOf(playerUuid);
		if (!lifecycle.join(actor, properties)) {
			return false;
		}
		joinedPlayers.add(playerUuid);
		Map<String, Object> snapshot = new LinkedHashMap<>(traits);
		snapshot.put(PLAYER_NAME_KEY, playerName);
		destination.traits(actor, snapshot);
		return true;
	}

	/**
	 * Records that a joined player moved or acted, which extends their active time. Players who are not joined are
	 * ignored, so no activity is measured for them.
	 *
	 * @param playerUuid the player's UUID
	 */
	public void markActive(UUID playerUuid) {
		if (joinedPlayers.contains(playerUuid)) {
			activitySource.markActive(actorOf(playerUuid));
		}
	}

	/**
	 * Sends the heartbeats still owed and then {@code player.quit} for a joined player.
	 *
	 * @param playerUuid the player's UUID
	 * @param reason why the player left: kicked, timed_out, disconnected or erroneous_state
	 * @return true when the quit was queued, false when the player was not joined
	 */
	public boolean quit(UUID playerUuid, String reason) {
		boolean queued = lifecycle.quit(actorOf(playerUuid), reason);
		joinedPlayers.remove(playerUuid);
		return queued;
	}

	/**
	 * Quits every joined player with one reason, used when the server stops.
	 *
	 * @param reason why the players left
	 */
	public void quitAll(String reason) {
		for (UUID playerUuid : joinedPlayers) {
			quit(playerUuid, reason);
		}
	}

	/**
	 * Returns how many players are joined right now.
	 *
	 * @return the joined player count
	 */
	public int joinedCount() {
		return joinedPlayers.size();
	}

	/**
	 * Stops the heartbeats and quits the players still joined with the reason {@code shutdown}. Call {@link #quitAll}
	 * first to give them a real reason.
	 */
	public void close() {
		lifecycle.close();
		joinedPlayers.clear();
	}

	private static Actor actorOf(UUID playerUuid) {
		return new Actor(ACTOR_KIND, playerUuid.toString());
	}
}
