package cc.fascinated.prism.client.delivery;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Holds the connection state and the one retry deadline that gates the next batch.
 *
 * <p>A configuration fault (unauthorized, archived project, setup, wrong URL) makes the client discard the batch and
 * wait 60 seconds before the next real batch is tried as a probe; the wait doubles to 5 minutes while the fault repeats.
 * A transient fault (unreachable, temporarily unavailable) waits 30 seconds for a batch given up on and doubles the same
 * way; retries within one batch do not double it. The batch given up on is kept and sent again once the wait has passed,
 * or sooner while the queue is full (see {@code PrismClient}).
 * Any reply that is not a fault clears the fault and resets both waits; the history of the last success and error is kept.
 *
 * <p>A deleted server ({@link ConnectionState#SERVER_DELETED}) is terminal: it has no wait and nothing clears it.
 */
public final class DeliveryMonitor implements AutoCloseable {

	private static final Duration CONFIGURATION_INITIAL_WAIT = Duration.ofSeconds(60);
	private static final Duration TRANSIENT_INITIAL_WAIT = Duration.ofSeconds(30);
	private static final Duration MAXIMUM_WAIT = Duration.ofMinutes(5);
	private static final System.Logger LOGGER = System.getLogger(DeliveryMonitor.class.getName());

	private final Clock clock;
	private final ConnectionHealthListener listener;
	private final ExecutorService listenerExecutor;
	private ConnectionHealth health;
	private Duration configurationWait = CONFIGURATION_INITIAL_WAIT;
	private Duration transientWait = TRANSIENT_INITIAL_WAIT;

	/**
	 * Starts in {@link ConnectionState#CONNECTING}, the state before the server has answered.
	 *
	 * @param clock the time source, replaced in tests
	 * @param listener called on every state change, on a thread of its own
	 */
	public DeliveryMonitor(Clock clock, ConnectionHealthListener listener) {
		this.clock = Objects.requireNonNull(clock, "clock");
		this.listener = Objects.requireNonNull(listener, "listener");
		this.listenerExecutor = Executors.newSingleThreadExecutor((task) -> Thread.ofPlatform().daemon().name("prism-client-health").unstarted(task));
		this.health = new ConnectionHealth(ConnectionState.CONNECTING, clock.instant(), null, null, null);
	}

	/**
	 * Returns the current health.
	 *
	 * @return an immutable snapshot
	 */
	public synchronized ConnectionHealth health() {
		return health;
	}

	/**
	 * Returns when the client may next send a batch during a fault.
	 *
	 * @return the deadline, or null when no fault is waiting
	 */
	public synchronized Instant nextAttemptAt() {
		return health.nextAttemptAt();
	}

	/** Records a batch the server accepted: the connection works and the history of successes is updated. */
	public synchronized void recordAccepted() {
		if (isTerminal(health.state())) {
			return;
		}
		Instant now = clock.instant();
		resetWaits();
		update(ConnectionState.OK, now, health.lastError(), null, now);
	}

	/**
	 * Records a reply that is not a connection fault, such as a refused batch. The server is reachable and accepts the
	 * key, so the fault is cleared; the success history is not changed.
	 */
	public synchronized void recordReply() {
		if (isTerminal(health.state())) {
			return;
		}
		resetWaits();
		update(ConnectionState.OK, health.lastSuccessAt(), health.lastError(), null, clock.instant());
	}

	/**
	 * Records that the server deleted this server ID. The state is terminal: it has no retry deadline and later replies
	 * do not clear it, so the client stops sending with this ID.
	 *
	 * @param error the problem behind the state
	 */
	public synchronized void recordServerDeleted(DeliveryError error) {
		update(ConnectionState.SERVER_DELETED, health.lastSuccessAt(), error, null, clock.instant());
	}

	/**
	 * Records a connection fault that ends a batch, and sets the deadline of the next batch. Each call doubles the wait of
	 * its kind, so the wait grows with every batch given up on, not with every retry of one batch.
	 *
	 * @param state the fault; must be one of the faults, not {@link ConnectionState#OK}
	 * @param error the problem behind the fault
	 * @throws IllegalArgumentException when the state is not a fault
	 */
	public synchronized void recordFault(ConnectionState state, DeliveryError error) {
		if (!isFault(state)) {
			throw new IllegalArgumentException("state " + state + " is not a connection fault");
		}
		if (isTerminal(health.state())) {
			return;
		}
		Instant now = clock.instant();
		Duration wait;
		if (isConfigurationFault(state)) {
			wait = configurationWait;
			configurationWait = doubled(configurationWait);
		} else {
			wait = transientWait;
			transientWait = doubled(transientWait);
		}
		update(state, health.lastSuccessAt(), error, now.plus(wait), now);
	}

	/**
	 * Records a transient fault on a batch that will be retried. It shows the state, the error and a deadline like
	 * {@link #recordFault}, but the transient wait is not doubled: the wait grows only when a batch is given up on.
	 *
	 * @param state the transient fault, {@link ConnectionState#UNREACHABLE} or {@link ConnectionState#TEMPORARILY_UNAVAILABLE}
	 * @param error the problem behind the fault
	 * @throws IllegalArgumentException when the state is not a transient fault
	 */
	public synchronized void recordRetryingFault(ConnectionState state, DeliveryError error) {
		if (!isFault(state) || isConfigurationFault(state)) {
			throw new IllegalArgumentException("state " + state + " is not a transient connection fault");
		}
		if (isTerminal(health.state())) {
			return;
		}
		Instant now = clock.instant();
		update(state, health.lastSuccessAt(), error, now.plus(transientWait), now);
	}

	/**
	 * Records a problem that does not change the connection state, such as one rejected point.
	 *
	 * @param error the problem
	 */
	public synchronized void recordError(DeliveryError error) {
		update(health.state(), health.lastSuccessAt(), error, health.nextAttemptAt(), clock.instant());
	}

	/** Stops notifying listeners. Calls made afterwards still update the health. */
	@Override
	public void close() {
		listenerExecutor.shutdown();
	}

	private void resetWaits() {
		configurationWait = CONFIGURATION_INITIAL_WAIT;
		transientWait = TRANSIENT_INITIAL_WAIT;
	}

	private void update(ConnectionState state, Instant lastSuccessAt, DeliveryError lastError, Instant nextAttemptAt, Instant now) {
		boolean stateChanged = state != health.state();
		health = new ConnectionHealth(state, stateChanged ? now : health.changedAt(), lastSuccessAt, lastError, nextAttemptAt);
		if (stateChanged) {
			notifyListener(health);
		}
	}

	private void notifyListener(ConnectionHealth snapshot) {
		try {
			listenerExecutor.execute(() -> {
				try {
					listener.onChange(snapshot);
				} catch (RuntimeException listenerFailure) {
					LOGGER.log(System.Logger.Level.WARNING, "prism connection health listener failed", listenerFailure);
				}
			});
		} catch (RejectedExecutionException closedMonitor) {
			LOGGER.log(System.Logger.Level.DEBUG, "prism connection health change after close not delivered", closedMonitor);
		}
	}

	private static Duration doubled(Duration wait) {
		Duration next = wait.multipliedBy(2);
		return next.compareTo(MAXIMUM_WAIT) > 0 ? MAXIMUM_WAIT : next;
	}

	/**
	 * Tells whether a state is a fault the client waits out, as opposed to the states of a working connection.
	 *
	 * @param state the state to check
	 * @return true for the fault states
	 */
	public static boolean isFault(ConnectionState state) {
		return switch (state) {
			case UNAUTHORIZED, PROJECT_ARCHIVED, INVALID_URL, UNREACHABLE, TEMPORARILY_UNAVAILABLE -> true;
			case NOT_CONFIGURED, CONNECTING, OK, SERVER_DELETED -> false;
		};
	}

	/**
	 * Tells whether a state ends the connection for good: nothing is retried, registered or sent with this server ID
	 * again, and only a new client with a new ID resumes delivery.
	 *
	 * @param state the state to check
	 * @return true for {@link ConnectionState#SERVER_DELETED}
	 */
	public static boolean isTerminal(ConnectionState state) {
		return state == ConnectionState.SERVER_DELETED;
	}

	/**
	 * Tells whether a fault comes from configuration, so retrying the same batch cannot help and the batch is discarded.
	 *
	 * @param state a fault state
	 * @return true for the faults a person must fix
	 */
	public static boolean isConfigurationFault(ConnectionState state) {
		return switch (state) {
			case UNAUTHORIZED, PROJECT_ARCHIVED, INVALID_URL -> true;
			case NOT_CONFIGURED, CONNECTING, OK, UNREACHABLE, TEMPORARILY_UNAVAILABLE, SERVER_DELETED -> false;
		};
	}
}
