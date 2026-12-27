package cc.fascinated.prism.client.collector;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Runs registered collectors on a timer and publishes their gauges to a {@link MetricSink}.
 *
 * <p>Collection runs on a fixed pool of worker threads, so a slow collector occupies at most one of them. A collector
 * has at most one round in flight: while a round is still running, its next ticks are skipped, and a round that
 * exceeds its timeout is reported as failed while its snapshot, when it finally arrives, is discarded. A failing
 * collector only affects its own status. {@link #close()} cancels the rounds that are still running.
 */
public final class CollectorScheduler implements AutoCloseable {

	private static final int COLLECTION_THREADS = 2;
	private static final int MAX_FAILURE_LENGTH = 256;

	/** The state of one registered collector; the volatile fields are read by {@link #statuses()}. */
	private static final class Registration<T> {

		private final String name;
		private final Collector<T> collector;
		private final CollectorOptions options;
		private final AtomicBoolean inFlight = new AtomicBoolean();
		private volatile ScheduledFuture<?> tick;
		private volatile CompletableFuture<T> round;
		private volatile Instant lastSuccessAt;
		private volatile Instant lastFailureAt;
		private volatile String lastFailure;
		/** The gauge series of the last successful publish; guarded by the registration's monitor. */
		private Set<SeriesKey> gaugeSeries = Set.of();

		private Registration(String name, Collector<T> collector, CollectorOptions options) {
			this.name = name;
			this.collector = collector;
			this.options = options;
		}
	}

	/** The identity of a gauge series: its name and label set. */
	private record SeriesKey(String name, Map<String, String> labels) {
	}

	/**
	 * Passes measurements on until the round's series cap is reached and counts the ones beyond it. It also remembers
	 * which gauge series the round emitted, dropped or not, so a series that vanished can be zeroed.
	 */
	private static final class CappedSink implements MetricSink {

		private final MetricSink delegate;
		private final int cap;
		private final Set<SeriesKey> gaugeSeries = new HashSet<>();
		private int published;
		private int dropped;

		private CappedSink(MetricSink delegate, int cap) {
			this.delegate = delegate;
			this.cap = cap;
		}

		@Override
		public void gauge(String name, Map<String, String> labels, double value) {
			gaugeSeries.add(new SeriesKey(name, Map.copyOf(labels)));
			if (admit()) {
				delegate.gauge(name, labels, value);
			}
		}

		@Override
		public void reading(String name, Map<String, String> labels, double value) {
			if (admit()) {
				delegate.gauge(name, labels, value);
			}
		}

		@Override
		public void counter(String name, Map<String, String> labels, double delta) {
			if (admit()) {
				delegate.counter(name, labels, delta);
			}
		}

		@Override
		public void histogram(String name, Map<String, String> labels, double value) {
			if (admit()) {
				delegate.histogram(name, labels, value);
			}
		}

		/**
		 * Sets each gauge series of the previous round that this round did not emit to 0, once. The zero is not
		 * remembered, so the series is forgotten after this round.
		 *
		 * @param previousGaugeSeries the gauge series of the previous successful publish
		 */
		private void zeroVanished(Set<SeriesKey> previousGaugeSeries) {
			for (SeriesKey vanished : previousGaugeSeries) {
				if (!gaugeSeries.contains(vanished) && admit()) {
					delegate.gauge(vanished.name(), vanished.labels(), 0);
				}
			}
		}

		private boolean admit() {
			if (published < cap) {
				published++;
				return true;
			}
			dropped++;
			return false;
		}
	}

	private final MetricSink sink;
	private final ScheduledExecutorService timer;
	private final ExecutorService workers;
	private final Map<String, Registration<?>> registrations = new ConcurrentHashMap<>();
	private volatile boolean closed;

	/**
	 * Starts the timer and the worker threads. Nothing runs until a collector is registered.
	 *
	 * @param sink receives every gauge the collectors publish
	 */
	public CollectorScheduler(MetricSink sink) {
		this.sink = Objects.requireNonNull(sink, "sink");
		this.timer = Executors.newSingleThreadScheduledExecutor((runnable) -> Thread.ofPlatform().daemon().name("prism-collector-timer").unstarted(runnable));
		this.workers = Executors.newFixedThreadPool(COLLECTION_THREADS, (runnable) -> Thread.ofPlatform().daemon().name("prism-collector-worker").unstarted(runnable));
	}

	/**
	 * Registers a collector and starts its rounds, the first one at once. A disabled collector is registered but never runs.
	 *
	 * @param name a unique name, used in the statuses and in failure descriptions
	 * @param collector the collector
	 * @param options enabled, interval, timeout and the series cap
	 * @param <T> the snapshot type
	 * @throws IllegalArgumentException when the name is blank or already registered
	 * @throws IllegalStateException when the scheduler is closed
	 */
	public synchronized <T> void register(String name, Collector<T> collector, CollectorOptions options) {
		Objects.requireNonNull(collector, "collector");
		Objects.requireNonNull(options, "options");
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("a collector needs a non-blank name");
		}
		if (closed) {
			throw new IllegalStateException("the collector scheduler is closed");
		}
		Registration<T> registration = new Registration<>(name, collector, options);
		if (registrations.putIfAbsent(name, registration) != null) {
			throw new IllegalArgumentException("a collector named '" + name + "' is already registered");
		}
		if (options.enabled()) {
			registration.tick = timer.scheduleWithFixedDelay(() -> startRound(registration), 0, options.interval().toNanos(), TimeUnit.NANOSECONDS);
		}
	}

	/**
	 * Returns the state of every registered collector, sorted by name.
	 *
	 * @return an immutable list
	 */
	public List<CollectorStatus> statuses() {
		return registrations.values().stream()
			.sorted((first, second) -> first.name.compareTo(second.name))
			.map((registration) -> new CollectorStatus(registration.name, registration.options.enabled(),
				registration.lastSuccessAt, registration.lastFailureAt, registration.lastFailure))
			.toList();
	}

	/**
	 * Stops the timer, cancels the rounds still running and shuts the workers down. Their snapshots are discarded.
	 * Calling it again does nothing.
	 */
	@Override
	public synchronized void close() {
		if (closed) {
			return;
		}
		closed = true;
		for (Registration<?> registration : registrations.values()) {
			ScheduledFuture<?> tick = registration.tick;
			if (tick != null) {
				tick.cancel(false);
			}
			CompletableFuture<?> round = registration.round;
			if (round != null) {
				round.cancel(true);
			}
		}
		timer.shutdownNow();
		workers.shutdownNow();
	}

	/**
	 * Starts one round unless the collector still has one in flight. Runs on the timer thread, so it only starts the
	 * work and never waits for it.
	 *
	 * @param registration the collector
	 * @param <T> the snapshot type
	 */
	private <T> void startRound(Registration<T> registration) {
		if (closed || !registration.inFlight.compareAndSet(false, true)) {
			return;
		}
		try {
			CompletableFuture<T> started = CompletableFuture.supplyAsync(registration.collector::collect, workers)
				.thenCompose((stage) -> stage);
			CompletableFuture<T> bounded = new CompletableFuture<>();
			started.whenComplete((snapshot, failure) -> {
				registration.inFlight.set(false);
				if (failure != null) {
					bounded.completeExceptionally(unwrap(failure));
				} else {
					bounded.complete(snapshot);
				}
			});
			ScheduledFuture<?> deadline = timer.schedule(() -> bounded.completeExceptionally(new TimeoutException("collector '"
				+ registration.name + "' did not finish within " + registration.options.timeout().toMillis() + " ms")),
				registration.options.timeout().toNanos(), TimeUnit.NANOSECONDS);
			registration.round = bounded;
			bounded.whenCompleteAsync((snapshot, failure) -> {
				deadline.cancel(false);
				if (failure != null) {
					recordFailure(registration, describe(unwrap(failure)));
				} else {
					publishRound(registration, snapshot);
				}
			}, workers);
		} catch (RuntimeException failure) {
			recordFailure(registration, describe(failure));
		}
	}

	/**
	 * Publishes a successful snapshot and records the outcome. A failing publish is isolated to this collector.
	 *
	 * @param registration the collector
	 * @param snapshot the snapshot
	 * @param <T> the snapshot type
	 */
	private <T> void publishRound(Registration<T> registration, T snapshot) {
		CappedSink cappedSink = new CappedSink(sink, registration.options.seriesCap());
		synchronized (registration) {
			try {
				registration.collector.publish(snapshot, cappedSink);
			} catch (RuntimeException failure) {
				recordFailure(registration, describe(failure));
				return;
			}
			cappedSink.zeroVanished(registration.gaugeSeries);
			registration.gaugeSeries = cappedSink.gaugeSeries;
		}
		if (cappedSink.dropped > 0) {
			recordFailure(registration, "published " + cappedSink.published + " measurements, dropped " + cappedSink.dropped
				+ " beyond the series cap of " + registration.options.seriesCap());
			return;
		}
		registration.lastSuccessAt = Instant.now();
	}

	private static void recordFailure(Registration<?> registration, String description) {
		registration.lastFailure = description;
		registration.lastFailureAt = Instant.now();
	}

	/**
	 * Undoes the wrapping that {@link CompletableFuture} adds, so the cause is described rather than the wrapper.
	 *
	 * @param failure the failure as the future reports it
	 * @return the underlying cause
	 */
	private static Throwable unwrap(Throwable failure) {
		if (failure instanceof CompletionException && failure.getCause() != null) {
			return failure.getCause();
		}
		return failure;
	}

	/**
	 * Describes a failure in one line without its stack trace, capped in length.
	 *
	 * @param failure the failure
	 * @return the description
	 */
	private static String describe(Throwable failure) {
		String message = failure.getMessage();
		String text = failure.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message);
		return text.length() > MAX_FAILURE_LENGTH ? text.substring(0, MAX_FAILURE_LENGTH) : text;
	}
}
