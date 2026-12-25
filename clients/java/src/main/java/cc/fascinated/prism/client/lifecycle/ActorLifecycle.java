package cc.fascinated.prism.client.lifecycle;

import cc.fascinated.prism.client.Actor;
import cc.fascinated.prism.client.ClientIp;
import cc.fascinated.prism.client.Point;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Reports the joins, heartbeats and quits of one kind of actor, such as the players of one server.
 *
 * <p>Each actor is serialized: its join, heartbeats and quit never interleave, and a quit always follows the
 * heartbeats before it. Heartbeats run on the lifecycle's own timer, and every quit sends the activity still
 * unreported. Each event carries the {@code player_name} given at join and the protected context of the options.
 * Once {@link #close()} starts, no actor joins again and every open actor quits with the reason {@code shutdown}.
 */
public final class ActorLifecycle implements AutoCloseable {

	/** The property every lifecycle event carries with the actor's ID, which the Minecraft player identity reads. */
	public static final String PLAYER_UUID_KEY = "player_uuid";
	private static final String PLAYER_NAME_KEY = "player_name";
	private static final String REJOIN_GRACE_KEY = "rejoin_grace_ms";
	private static final String WINDOW_KEY = "window_ms";
	private static final String ACTIVE_KEY = "active_ms";
	private static final String REASON_KEY = "reason";
	private static final String SHUTDOWN_REASON = "shutdown";
	private static final int MAX_REASON_LENGTH = 64;
	static final Set<String> RESERVED_HEARTBEAT_KEYS = Set.of(PLAYER_NAME_KEY, PLAYER_UUID_KEY, REJOIN_GRACE_KEY, WINDOW_KEY, ACTIVE_KEY, REASON_KEY);
	private static final Pattern REASON_PATTERN = Pattern.compile("(?!\\s*$)[^\\p{Cc}]+");
	private static final int MAX_HEARTBEAT_PROPERTIES = 8;

	/** The state of one joined actor; every access holds its monitor. */
	private static final class Session {

		private final String playerName;
		private boolean joined;
		private boolean retired;

		private Session(String playerName) {
			this.playerName = playerName;
		}
	}

	private final EventSink eventSink;
	private final LifecycleOptions options;
	private final ActivitySource activitySource;
	private final LongSupplier nanoClock;
	private final ConcurrentHashMap<Actor, Session> sessions = new ConcurrentHashMap<>();
	/** Operations hold the read side; close takes the write side so no join is in flight while it snapshots the actors. */
	private final ReentrantReadWriteLock shutdownLock = new ReentrantReadWriteLock();
	private final ScheduledExecutorService heartbeatTimer;
	private boolean closed;

	/**
	 * Starts the heartbeat timer.
	 *
	 * @param eventSink where the events go
	 * @param options event names, protected context, heartbeat interval, rejoin grace and presence-only mode
	 * @param activitySource measures active time; may be null only when the options are presence-only
	 * @param nanoClock the monotonic clock in nanoseconds
	 * @throws IllegalArgumentException when activity is measured but no activity source is given
	 */
	public ActorLifecycle(EventSink eventSink, LifecycleOptions options, ActivitySource activitySource, LongSupplier nanoClock) {
		this.eventSink = Objects.requireNonNull(eventSink, "eventSink");
		this.options = Objects.requireNonNull(options, "options");
		this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
		if (activitySource == null && !options.presenceOnly()) {
			throw new IllegalArgumentException("an activity source is required unless the options are presence-only");
		}
		this.activitySource = activitySource;
		this.heartbeatTimer = Executors.newSingleThreadScheduledExecutor((runnable) -> Thread.ofPlatform().daemon().name("prism-lifecycle").unstarted(runnable));
		long intervalMillis = options.heartbeatInterval().toMillis();
		this.heartbeatTimer.scheduleWithFixedDelay(this::heartbeatRound, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
	}

	/**
	 * Sends the join of an actor. The actor's properties must include {@code player_name}; the rejoin grace of the
	 * options is written into the join and frozen there.
	 *
	 * @param actor the actor that joined
	 * @param properties the join's properties, including {@code player_name}; may be null when only the name is needed
	 * @return true when the join was queued; false when the actor is already joined, the lifecycle is closed or the queue refused it
	 * @throws IllegalArgumentException when {@code player_name} is missing or blank, or the properties break the point limits
	 */
	public boolean join(Actor actor, Map<String, Object> properties) {
		return join(actor, properties, null);
	}

	/**
	 * Same as {@link #join(Actor, Map)}, and sends the player's address with the join so the server can resolve the
	 * country. The address travels only on this join; it is not repeated on later events.
	 *
	 * @param actor the actor that joined
	 * @param properties the join's properties, including {@code player_name}
	 * @param clientIp the player's address, or null
	 * @return true when the join was queued
	 * @throws IllegalArgumentException when {@code player_name} is missing or blank, or the properties break the point limits
	 */
	public boolean join(Actor actor, Map<String, Object> properties, ClientIp clientIp) {
		Objects.requireNonNull(actor, "actor");
		Map<String, Object> given = properties == null ? Map.of() : properties;
		if (!(given.get(PLAYER_NAME_KEY) instanceof String playerName) || playerName.isBlank()) {
			throw new IllegalArgumentException("join needs a non-blank " + PLAYER_NAME_KEY);
		}
		Map<String, Object> eventProperties = new LinkedHashMap<>(given);
		eventProperties.putAll(options.protectedContext());
		eventProperties.put(PLAYER_UUID_KEY, actor.id());
		eventProperties.put(REJOIN_GRACE_KEY, options.rejoinGrace().toMillis());
		Point joinPoint = new Point(options.joinEvent(), null, eventProperties, actor);
		shutdownLock.readLock().lock();
		try {
			if (closed) {
				return false;
			}
			while (true) {
				Session session = sessions.computeIfAbsent(actor, (key) -> new Session(playerName));
				synchronized (session) {
					if (session.retired) {
						continue;
					}
					if (session.joined) {
						return false;
					}
					boolean queued = eventSink.queue(joinPoint, clientIp);
					if (!queued) {
						retire(actor, session);
						return false;
					}
					if (!options.presenceOnly()) {
						activitySource.begin(actor, nanoClock.getAsLong());
					}
					session.joined = true;
					return true;
				}
			}
		} finally {
			shutdownLock.readLock().unlock();
		}
	}

	/**
	 * Sends one heartbeat with the given activity. Use it when the caller measures active time itself; a lifecycle with
	 * an activity source already sends its own heartbeats with the time it measured.
	 *
	 * @param actor the joined actor
	 * @param windowMillis the length of the span, 0 to 300000
	 * @param activeMillis the active part of the span, 0 up to the window
	 * @return true when the heartbeat was queued; false when the actor is not joined or the queue refused it
	 * @throws IllegalArgumentException when the window or the active time is out of range
	 * @throws IllegalStateException when the options are presence-only
	 */
	public boolean heartbeat(Actor actor, long windowMillis, long activeMillis) {
		Objects.requireNonNull(actor, "actor");
		if (options.presenceOnly()) {
			throw new IllegalStateException("presence-only lifecycles take no activity");
		}
		ActivityWindow window = new ActivityWindow(windowMillis, activeMillis);
		return withJoinedSession(actor, (session) -> sendHeartbeat(actor, session, window));
	}

	/**
	 * Sends the quit of an actor: first the heartbeats for the activity still unreported, then the quit carrying the last
	 * span. The actor is forgotten afterwards, so a later join starts a new visit.
	 *
	 * @param actor the actor that quit
	 * @param reason why the actor quit, 1 to 64 characters without control characters
	 * @return true when the quit was queued; false when the actor is not joined or the queue refused it
	 * @throws IllegalArgumentException when the reason is invalid
	 */
	public boolean quit(Actor actor, String reason) {
		Objects.requireNonNull(actor, "actor");
		validateReason(reason);
		return withJoinedSession(actor, (session) -> endSession(actor, session, reason));
	}

	/**
	 * Sends one heartbeat for every joined actor, with the activity measured since its previous heartbeat. The lifecycle's
	 * timer calls this every heartbeat interval; calling it again only adds heartbeats.
	 */
	public void heartbeatRound() {
		shutdownLock.readLock().lock();
		try {
			if (closed) {
				return;
			}
			for (Actor actor : List.copyOf(sessions.keySet())) {
				Session session = sessions.get(actor);
				if (session == null) {
					continue;
				}
				synchronized (session) {
					if (session.retired || !session.joined) {
						continue;
					}
					List<ActivityWindow> windows = options.presenceOnly() ? List.of() : activitySource.drain(actor, nanoClock.getAsLong());
					if (windows.isEmpty()) {
						sendHeartbeat(actor, session, null);
					}
					for (ActivityWindow window : windows) {
						sendHeartbeat(actor, session, window);
					}
				}
			}
		} finally {
			shutdownLock.readLock().unlock();
		}
	}

	/**
	 * Stops the heartbeat timer, then quits every joined actor with the reason {@code shutdown}. Joins after this call
	 * are refused. Calling it again does nothing.
	 */
	@Override
	public void close() {
		shutdownLock.writeLock().lock();
		try {
			if (closed) {
				return;
			}
			closed = true;
			heartbeatTimer.shutdownNow();
			for (Actor actor : List.copyOf(sessions.keySet())) {
				Session session = sessions.get(actor);
				if (session == null) {
					continue;
				}
				synchronized (session) {
					if (!session.retired && session.joined) {
						endSession(actor, session, SHUTDOWN_REASON);
					}
				}
			}
		} finally {
			shutdownLock.writeLock().unlock();
		}
	}

	/**
	 * Runs an operation on a joined actor under its monitor and the shutdown read lock.
	 *
	 * @param actor the actor
	 * @param operation the operation, run only when the actor is joined
	 * @return the operation's result, or false when the lifecycle is closed or the actor is not joined
	 */
	private boolean withJoinedSession(Actor actor, SessionOperation operation) {
		shutdownLock.readLock().lock();
		try {
			if (closed) {
				return false;
			}
			Session session = sessions.get(actor);
			if (session == null) {
				return false;
			}
			synchronized (session) {
				if (session.retired || !session.joined) {
					return false;
				}
				return operation.apply(session);
			}
		} finally {
			shutdownLock.readLock().unlock();
		}
	}

	/**
	 * Removes a session that never joined, so the next join starts again.
	 *
	 * @param actor the actor
	 * @param session the session, whose monitor the caller holds
	 */
	private void retire(Actor actor, Session session) {
		session.retired = true;
		sessions.remove(actor, session);
	}

	/**
	 * Sends the heartbeats for the unreported activity, then the quit, and forgets the actor.
	 *
	 * @param actor the actor
	 * @param session the session, whose monitor the caller holds
	 * @param reason why the actor quit
	 * @return true when the quit was queued
	 */
	private boolean endSession(Actor actor, Session session, String reason) {
		List<ActivityWindow> windows = options.presenceOnly() ? List.of() : activitySource.drain(actor, nanoClock.getAsLong());
		for (int index = 0; index < windows.size() - 1; index++) {
			sendHeartbeat(actor, session, windows.get(index));
		}
		ActivityWindow lastWindow = windows.isEmpty() ? null : windows.get(windows.size() - 1);
		Map<String, Object> properties = eventProperties(actor, session);
		properties.put(REASON_KEY, reason);
		if (lastWindow != null) {
			properties.put(WINDOW_KEY, lastWindow.windowMillis());
			properties.put(ACTIVE_KEY, lastWindow.activeMillis());
		}
		boolean queued = eventSink.queue(new Point(options.quitEvent(), null, properties, actor), null);
		if (activitySource != null) {
			activitySource.release(actor);
		}
		session.retired = true;
		session.joined = false;
		sessions.remove(actor, session);
		return queued;
	}

	/**
	 * Queues one heartbeat, with the span's activity unless the options are presence-only or the span is null.
	 *
	 * @param actor the actor
	 * @param session the session of the actor
	 * @param window the span, or null for a presence-only heartbeat
	 * @return true when the heartbeat was queued
	 */
	private boolean sendHeartbeat(Actor actor, Session session, ActivityWindow window) {
		Map<String, Object> properties = eventProperties(actor, session);
		properties.putAll(heartbeatProperties(actor));
		if (window != null && !options.presenceOnly()) {
			properties.put(WINDOW_KEY, window.windowMillis());
			properties.put(ACTIVE_KEY, window.activeMillis());
		}
		return eventSink.queue(new Point(options.heartbeatEvent(), null, properties, actor), null);
	}

	/**
	 * Reads the extra heartbeat properties of one actor and keeps only the valid ones. A supplier that throws, or an
	 * entry with a reserved key or an invalid value, is dropped here, so a bad reading never stops the heartbeat timer
	 * or the heartbeat itself.
	 *
	 * @param actor the actor
	 * @return an immutable map of at most {@value #MAX_HEARTBEAT_PROPERTIES} properties
	 */
	private Map<String, Object> heartbeatProperties(Actor actor) {
		Map<String, Object> supplied;
		try {
			supplied = options.heartbeatProperties().apply(actor);
		} catch (RuntimeException failure) {
			return Map.of();
		}
		if (supplied == null) {
			return Map.of();
		}
		Map<String, Object> kept = new LinkedHashMap<>();
		for (Map.Entry<String, Object> entry : supplied.entrySet()) {
			if (kept.size() == MAX_HEARTBEAT_PROPERTIES) {
				break;
			}
			if (entry.getKey() == null || entry.getValue() == null || RESERVED_HEARTBEAT_KEYS.contains(entry.getKey())) {
				continue;
			}
			if (isValidProperty(entry.getKey(), entry.getValue())) {
				kept.put(entry.getKey(), entry.getValue());
			}
		}
		return Map.copyOf(kept);
	}

	/**
	 * Checks one property the same way the event does, so an invalid entry is found before the heartbeat is built.
	 *
	 * @param key the property key
	 * @param value the property value
	 * @return true when the event accepts the property
	 */
	private boolean isValidProperty(String key, Object value) {
		try {
			new Point(options.heartbeatEvent(), null, Map.of(key, value), null);
			return true;
		} catch (IllegalArgumentException invalid) {
			return false;
		}
	}

	/**
	 * Builds the properties every event of a session carries: the player's name and UUID and the protected context.
	 *
	 * @param actor the actor, whose ID is the player's UUID
	 * @param session the session
	 * @return a mutable map
	 */
	private Map<String, Object> eventProperties(Actor actor, Session session) {
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put(PLAYER_NAME_KEY, session.playerName);
		properties.putAll(options.protectedContext());
		properties.put(PLAYER_UUID_KEY, actor.id());
		return properties;
	}

	/**
	 * Checks a quit reason against the same rule the server applies to it.
	 *
	 * @param reason the reason
	 * @throws IllegalArgumentException when the reason is null, too long, blank or has control characters
	 */
	private static void validateReason(String reason) {
		if (reason == null || reason.length() > MAX_REASON_LENGTH || !REASON_PATTERN.matcher(reason).matches()) {
			throw new IllegalArgumentException("quit reason must be 1 to " + MAX_REASON_LENGTH
				+ " characters without control characters and not only whitespace");
		}
	}

	/** An operation that needs a joined session. */
	@FunctionalInterface
	private interface SessionOperation {

		/**
		 * @param session the joined session, whose monitor the caller holds
		 * @return the result
		 */
		boolean apply(Session session);
	}
}
