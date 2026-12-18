package cc.fascinated.prism.client.lifecycle;

import cc.fascinated.prism.client.Actor;
import cc.fascinated.prism.client.Point;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * How one kind of actor is reported: the event names, the context every event carries, how often heartbeats go out,
 * how long a quick reconnect still counts as the same visit, and whether activity is measured.
 *
 * <p>Use {@link #backend} for a server's own players and {@link #network} for a proxy's players, which send presence
 * only and never invent active time. The heartbeat properties add per-actor facts to normal heartbeats only; a join,
 * a quit and any extra event are never affected.
 *
 * @param joinEvent the event sent when an actor joins
 * @param heartbeatEvent the event sent at every heartbeat
 * @param quitEvent the event sent when an actor quits
 * @param protectedContext properties every event carries, such as {@code server}; a caller cannot override them
 * @param heartbeatInterval time between heartbeats, 1 second to 5 minutes
 * @param rejoinGrace how long a quick reconnect joins the previous visit, 0 to 5 minutes; frozen into each join
 * @param presenceOnly true to send presence only, without {@code window_ms} and {@code active_ms}
 * @param heartbeatProperties the extra properties of one actor's heartbeat, such as a ping; the timing and identity
 * fields are never overridden, and the lifecycle drops entries that are reserved or invalid
 */
public record LifecycleOptions(
	String joinEvent,
	String heartbeatEvent,
	String quitEvent,
	Map<String, Object> protectedContext,
	Duration heartbeatInterval,
	Duration rejoinGrace,
	boolean presenceOnly,
	Function<Actor, Map<String, Object>> heartbeatProperties
) {

	private static final Duration MIN_HEARTBEAT_INTERVAL = Duration.ofSeconds(1);
	/** One heartbeat covers at most one window, so the interval never exceeds the longest window. */
	private static final Duration MAX_HEARTBEAT_INTERVAL = Duration.ofMillis(ActivityWindow.MAX_WINDOW_MILLIS);
	private static final Duration MAX_REJOIN_GRACE = Duration.ofMinutes(5);
	private static final Set<String> RESERVED_KEYS = Set.of("player_name", "player_uuid", "reason", "rejoin_grace_ms", "window_ms", "active_ms");
	private static final Function<Actor, Map<String, Object>> NO_HEARTBEAT_PROPERTIES = (actor) -> Map.of();

	/**
	 * Checks the events, the context and the timings.
	 *
	 * @throws IllegalArgumentException when an event name or context value is invalid, a reserved key is in the context,
	 * the heartbeat interval is outside 1 second to 5 minutes or the rejoin grace is outside 0 to 5 minutes
	 */
	public LifecycleOptions {
		Objects.requireNonNull(protectedContext, "protectedContext");
		Objects.requireNonNull(heartbeatInterval, "heartbeatInterval");
		Objects.requireNonNull(rejoinGrace, "rejoinGrace");
		Objects.requireNonNull(heartbeatProperties, "heartbeatProperties");
		new Point(joinEvent, null, protectedContext, null);
		new Point(heartbeatEvent, null, Map.of(), null);
		new Point(quitEvent, null, Map.of(), null);
		protectedContext = Map.copyOf(protectedContext);
		for (String key : protectedContext.keySet()) {
			if (RESERVED_KEYS.contains(key)) {
				throw new IllegalArgumentException("the protected context must not set '" + key + "'");
			}
		}
		if (heartbeatInterval.compareTo(MIN_HEARTBEAT_INTERVAL) < 0 || heartbeatInterval.compareTo(MAX_HEARTBEAT_INTERVAL) > 0) {
			throw new IllegalArgumentException("heartbeatInterval must be between 1 second and 5 minutes");
		}
		if (rejoinGrace.isNegative() || rejoinGrace.compareTo(MAX_REJOIN_GRACE) > 0) {
			throw new IllegalArgumentException("rejoinGrace must be between 0 and 5 minutes");
		}
	}

	/**
	 * Options for a player on a server: {@code player.join}, {@code player.heartbeat} and {@code player.quit}, with
	 * activity measured, a 30 second heartbeat and a 60 second rejoin grace.
	 *
	 * @param protectedContext properties every event carries, such as {@code server}
	 * @return the options with no heartbeat properties
	 */
	public static LifecycleOptions backend(Map<String, Object> protectedContext) {
		return new LifecycleOptions("player.join", "player.heartbeat", "player.quit", protectedContext, Duration.ofSeconds(30), Duration.ofSeconds(60), false, NO_HEARTBEAT_PROPERTIES);
	}

	/**
	 * Returns the same options with a different supplier of heartbeat properties.
	 *
	 * @param heartbeatProperties the supplier, called once per actor on each normal heartbeat
	 * @return the new options
	 */
	public LifecycleOptions withHeartbeatProperties(Function<Actor, Map<String, Object>> heartbeatProperties) {
		return new LifecycleOptions(joinEvent, heartbeatEvent, quitEvent, protectedContext, heartbeatInterval, rejoinGrace, presenceOnly, heartbeatProperties);
	}

	/**
	 * Options for a player behind a proxy: {@code network.join}, {@code network.heartbeat} and {@code network.quit}, presence
	 * only, with a 30 second heartbeat and a 60 second rejoin grace.
	 *
	 * @param protectedContext properties every event carries, such as the proxy's {@code server}
	 * @return the options with no heartbeat properties
	 */
	public static LifecycleOptions network(Map<String, Object> protectedContext) {
		return new LifecycleOptions("network.join", "network.heartbeat", "network.quit", protectedContext, Duration.ofSeconds(30), Duration.ofSeconds(60), true, NO_HEARTBEAT_PROPERTIES);
	}
}
