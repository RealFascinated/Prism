package cc.fascinated.prism.minecraft.paper;

import cc.fascinated.prism.client.Actor;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.paper.scheduler.ServerTasks;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * Keeps the latest ping of each joined player on this server, so the player's heartbeat can carry it. Readings are
 * taken on the player's own thread at the heartbeat cadence. A reading outside the range, and a player who quit, leave
 * no ping, so nothing stale or zero is ever sent.
 */
public final class PingCollector {

	/** The longest ping a reading may report; a higher reading is a faulty value, not a slow connection. */
	static final int MAX_PING_MILLIS = 60_000;
	private static final String PING_KEY = "ping_ms";

	private final BooleanSupplier enabled;
	private final Map<String, Integer> pings = new ConcurrentHashMap<>();

	/**
	 * Creates the collector.
	 *
	 * @param enabled whether the {@code collectors.ping} setting is on, read at each reading and heartbeat
	 */
	public PingCollector(BooleanSupplier enabled) {
		this.enabled = enabled;
	}

	/**
	 * Starts reading every online player's ping on its own thread at the heartbeat cadence.
	 *
	 * @param tasks the scheduler that runs each reading on the thread that owns the player
	 * @return cancels the readings
	 */
	public Runnable start(ServerTasks tasks) {
		return tasks.scheduleRepeating(PluginRuntime.HEARTBEAT_INTERVAL, () -> {
			for (Player player : Bukkit.getOnlinePlayers()) {
				tasks.runOnSenderThread(player, () -> record(player.getUniqueId(), player.getPing()));
			}
		});
	}

	/**
	 * Stores a player's reading. A reading outside 0 to {@link #MAX_PING_MILLIS} removes the player's earlier ping
	 * instead of keeping it.
	 *
	 * @param playerUuid the player's UUID
	 * @param pingMillis the reading in milliseconds
	 */
	void record(UUID playerUuid, int pingMillis) {
		if (!enabled.getAsBoolean()) {
			return;
		}
		String actorId = playerUuid.toString();
		if (pingMillis < 0 || pingMillis > MAX_PING_MILLIS) {
			pings.remove(actorId);
			return;
		}
		pings.put(actorId, pingMillis);
	}

	/**
	 * Forgets a player's ping when they quit, so their final heartbeat cannot carry a stale reading.
	 *
	 * @param playerUuid the player's UUID
	 */
	public void forget(UUID playerUuid) {
		pings.remove(playerUuid.toString());
	}

	/**
	 * Returns the extra heartbeat properties of one player: their ping when a valid reading is held.
	 *
	 * @param actor the player's actor, whose ID is the player's UUID
	 * @return the property map, empty while sampling is off or no reading is held
	 */
	public Map<String, Object> heartbeatProperties(Actor actor) {
		Integer ping = enabled.getAsBoolean() ? pings.get(actor.id()) : null;
		return ping == null ? Map.of() : Map.of(PING_KEY, ping);
	}
}
