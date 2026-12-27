package cc.fascinated.prism.client;

import cc.fascinated.prism.client.delivery.ConnectionHealth;
import cc.fascinated.prism.client.delivery.ConnectionHealthListener;
import cc.fascinated.prism.client.delivery.ConnectionState;
import cc.fascinated.prism.client.delivery.DeliveryError;
import cc.fascinated.prism.client.delivery.DeliveryMonitor;
import cc.fascinated.prism.client.delivery.DeliveryStats;
import cc.fascinated.prism.client.collector.CollectorScheduler;
import cc.fascinated.prism.client.generated.ApiClient;
import cc.fascinated.prism.client.generated.ApiException;
import cc.fascinated.prism.client.generated.model.IngestEvent;
import cc.fascinated.prism.client.generated.model.IngestMetric;
import cc.fascinated.prism.client.generated.model.IngestRequest;
import cc.fascinated.prism.client.generated.model.IngestResponse;
import cc.fascinated.prism.client.generated.model.RejectedEvent;
import cc.fascinated.prism.client.generated.model.RejectedMetric;
import cc.fascinated.prism.client.lifecycle.ActivitySource;
import cc.fascinated.prism.client.lifecycle.ActorLifecycle;
import cc.fascinated.prism.client.lifecycle.LifecycleOptions;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Records points to a Prism server in the background.
 *
 * <p>{@link #queuePoint(Point)} returns immediately, never throws and is safe to call from any thread. A single
 * daemon thread sends the queued points in batches, every flush interval or as soon as a full batch is waiting, and
 * retries temporary failures, and keeps one batch whose retries ran out during an outage to send it again under the same
 * batch ID. Problems that lose points are reported to the error listener instead of being thrown.
 * The connection state and the time of the next attempt are available from {@link #health()}.
 *
 * <pre>{@code
 * try (PrismClient prismClient = new PrismClient("https://prism.example.com/api", "api key")) {
 *     prismClient.queuePoint(new Point("name", 1.5, Map.of("property1", "value1")));
 * }
 * }</pre>
 *
 * <p>The classes in the {@code generated} package are internal and not part of the API of this client.
 */
public final class PrismClient implements AutoCloseable {

	/** The event that replaces a player's traits in one snapshot. */
	static final String TRAITS_EVENT_NAME = "prism.actor_traits";
	/** The property the client owns on every traits snapshot. */
	static final String TRAIT_REVISION_KEY = "trait_revision";
	private static final UUID PROCESS_INSTANCE_ID = UUID.randomUUID();
	private static final String API_VERSION = "v1";
	/** Bytes reserved for the request fields other than the items. */
	private static final long ENVELOPE_BYTES = 512L;
	/** The problem code the server sends when it deleted this server ID; the reply status is not part of the contract. */
	private static final String SERVER_DELETED_CODE = "server_deleted";
	private static final String NOT_PRISM_HINT = " - this does not look like a Prism response; check the configured endpoint URL";
	private static final ObjectMapper PROBLEM_MAPPER = new ObjectMapper();
	/**
	 * Spacing of the probes sent while the queue is full during a fault. It keeps the request rate close to that of the
	 * retry rounds it replaces, about one request every 2 seconds, and spaces the requests evenly. Not a setting.
	 */
	private static final Duration FULL_QUEUE_PROBE_INTERVAL = Duration.ofSeconds(2);
	private static final int MAX_BODY_EXCERPT = 300;
	private static final int MAX_MESSAGE_LENGTH = 512;
	private static final int HTTP_UNAUTHORIZED = 401;
	private static final int HTTP_FORBIDDEN = 403;
	private static final int HTTP_NOT_FOUND = 404;
	private static final int HTTP_TOO_MANY_REQUESTS = 429;
	private static final System.Logger LOGGER = System.getLogger(PrismClient.class.getName());

	private final ApiClient apiClient;
	/**
	 * Kept for the client's lifetime because {@link ApiClient#getObjectMapper()} returns a new copy with cold serializer
	 * caches on every call.
	 */
	private final ObjectMapper objectMapper;
	private final String apiKey;
	private final String ingestUrl;
	private final Duration requestTimeout;
	private final Duration flushInterval;
	private final int maxBatchSize;
	private final int maxRetries;
	private final Duration initialBackoff;
	private final Duration maxBackoff;
	private final Duration closeTimeout;
	private final Consumer<PrismError> errorListener;
	private final Map<String, Object> defaultProperties;
	private final LinkedBlockingQueue<QueuedItem> queue;
	/** Items taken from the queue that did not fit the last batch; only the worker thread adds and takes them, so they go first. */
	private final Deque<QueuedItem> carried = new ConcurrentLinkedDeque<>();
	private final DeliveryCounter enqueued = new DeliveryCounter();
	private final DeliveryCounter queued = new DeliveryCounter();
	private final DeliveryCounter inFlight = new DeliveryCounter();
	private final DeliveryCounter sent = new DeliveryCounter();
	private final DeliveryCounter failed = new DeliveryCounter();
	private final DeliveryCounter retries = new DeliveryCounter();
	private final DeliveryCounter dropped = new DeliveryCounter();
	private final AtomicLong settledCount = new AtomicLong();
	private final AtomicLong failedBatchCount = new AtomicLong();
	private final AtomicLong serverOverflowCount = new AtomicLong();
	private final ReentrantLock lock = new ReentrantLock();
	private final Condition workerWakeup = lock.newCondition();
	private final Condition progress = lock.newCondition();
	private final Thread worker;
	private final DeliveryMonitor monitor;
	private final Clock clock;
	private final MetricRegistry metrics;
	private final CollectorScheduler collectors;
	private final List<ActorLifecycle> lifecycles = new CopyOnWriteArrayList<>();
	private final ScheduledExecutorService metricsScheduler;
	private boolean flushRequested;
	private boolean stopping;
	private volatile boolean closed;
	private CompletableFuture<Void> closeFuture;
	/**
	 * When the next probe may go out while the queue is full during a fault: at once, then at most one per
	 * {@link #FULL_QUEUE_PROBE_INTERVAL}. Read and written by the worker thread only.
	 */
	private Instant nextSaturationProbeAt;
	/**
	 * Set when close starts while the connection already holds a transient fault. The next send is then the last try:
	 * retry waits are cut short and a failure ends the queue at once. Any reply that shows the connection works again
	 * clears it, including one that rejects only that batch.
	 */
	private volatile boolean lastTryOnClose;
	/**
	 * The one batch whose retries ran out during a temporary fault while the client was open. It is sent first again once
	 * the fault's wait has passed, or at the next probe while the queue is full, with the same batch ID. Its points count
	 * as queued; written by the worker thread only.
	 */
	private volatile Batch keptBatch;
	/** Counts the batches kept so far, so {@link #flush()} can return when one is kept while it waits. */
	private final AtomicLong keptCount = new AtomicLong();

	/**
	 * Creates a client with the default options.
	 *
	 * @param baseUrl API base URL, for example {@code https://prism.example.com/api}
	 * @param apiKey project API key
	 */
	public PrismClient(String baseUrl, String apiKey) {
		this(new Builder().baseUrl(baseUrl).apiKey(apiKey), Clock.systemUTC());
	}

	/**
	 * Starts the client on the given clock. The clock decides when a fault's wait has passed, so tests replace it.
	 *
	 * @param builder the validated options
	 * @param clock the time source for fault waits
	 */
	PrismClient(Builder builder, Clock clock) {
		this.clock = clock;
		String baseUrl = Objects.requireNonNull(builder.baseUrl, "baseUrl");
		this.apiKey = Objects.requireNonNull(builder.apiKey, "apiKey");
		this.apiClient = new ApiClient();
		apiClient.updateBaseUri(baseUrl);
		apiClient.setReadTimeout(builder.requestTimeout);
		apiClient.setConnectTimeout(builder.requestTimeout);
		this.objectMapper = apiClient.getObjectMapper();
		this.ingestUrl = apiClient.getBaseUri() + "/v1/ingest";
		this.requestTimeout = builder.requestTimeout;
		this.flushInterval = builder.flushInterval;
		this.maxBatchSize = builder.maxBatchSize;
		this.maxRetries = builder.maxRetries;
		this.initialBackoff = builder.initialBackoff;
		this.maxBackoff = builder.maxBackoff;
		this.closeTimeout = builder.closeTimeout;
		this.errorListener = builder.errorListener;
		this.defaultProperties = builder.defaultProperties;
		this.queue = new LinkedBlockingQueue<>(builder.maxQueueSize);
		this.monitor = new DeliveryMonitor(clock, builder.healthListener);
		this.metrics = new MetricRegistry(builder.maxSeriesPerMetric, builder.defaultLabels, (reason, message, metricName) ->
			report(new PrismError(reason, message, 0, 0, null)), System.currentTimeMillis());
		this.collectors = new CollectorScheduler(new RegistryMetricSink(metrics));
		this.worker = Thread.ofPlatform().daemon().name("prism-client").start(this::runWorker);
		this.metricsScheduler = Executors.newSingleThreadScheduledExecutor(
			(task) -> Thread.ofPlatform().daemon().name("prism-client-metrics").unstarted(task));
		long metricsIntervalMillis = builder.metricsFlushInterval.toMillis();
		this.metricsScheduler.scheduleWithFixedDelay(() -> {
			collectMetrics();
			requestSend();
		}, metricsIntervalMillis, metricsIntervalMillis, TimeUnit.MILLISECONDS);
	}

	/**
	 * Starts building a client with custom options.
	 *
	 * @return a new builder
	 */
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * Queues a point for sending. Never blocks and never throws. The default properties are added
	 * to the point's own properties, and the point's keys win.
	 *
	 * <p>When the point is not queued the reason goes to the error listener: {@link PrismError.Reason#QUEUE_FULL},
	 * {@link PrismError.Reason#CLOSED} after {@link #close()}, or {@link PrismError.Reason#INVALID_POINT}
	 * when the point is null or has more than 64 properties once the defaults are added. Once the server deleted its ID
	 * ({@link ConnectionState#SERVER_DELETED}) points are refused without a report, since the deletion was reported once.
	 *
	 * @param point the point to record
	 * @return true when the point was queued, false when it was dropped
	 */
	public boolean queuePoint(Point point) {
		return queueEvent(point, null);
	}

	/**
	 * Queues a point together with the player's address, for a {@code network.join} event that the server reads the
	 * country from. Behaves like {@link #queuePoint(Point)} otherwise, and the address travels in the same queue and batch.
	 *
	 * <p>Only the event body carries the address. It is never added to the properties, and it never appears in the
	 * reasons reported to the error listener or in {@code toString} output. The server accepts it only on events it
	 * declares as taking an address, and only with a SECRET key.
	 *
	 * @param point the point to record
	 * @param clientIp the player's address
	 * @return true when the point was queued, false when it was dropped
	 */
	public boolean queueWithClientIp(Point point, ClientIp clientIp) {
		if (clientIp == null) {
			refuse(PrismError.Reason.INVALID_POINT, "client address is null", false);
			return false;
		}
		return queueEvent(point, clientIp);
	}

	/**
	 * Checks a point and puts it in the queue, with the address when one is given.
	 *
	 * @param point the point to record
	 * @param clientIp the player's address, or null when the point has none
	 * @return true when the point was queued, false when it was dropped
	 */
	private boolean queueEvent(Point point, ClientIp clientIp) {
		if (point == null) {
			refuse(PrismError.Reason.INVALID_POINT, "point is null", false);
			return false;
		}
		if (closed) {
			refuse(PrismError.Reason.CLOSED, "client is closed, point '" + point.name() + "' dropped", false);
			return false;
		}
		if (serverDeleted()) {
			dropWhileDeleted(false);
			return false;
		}
		Map<String, Object> properties = mergeDefaults(point.properties());
		if (properties.size() > IngestLimits.MAX_PROPERTIES_PER_EVENT) {
			refuse(PrismError.Reason.INVALID_POINT,
				"point '" + point.name() + "' has " + properties.size() + " properties with the defaults, the limit is "
					+ IngestLimits.MAX_PROPERTIES_PER_EVENT, false);
			return false;
		}
		return enqueue(new QueuedItem(point, properties, OffsetDateTime.now(), clientIp, null), "point '" + point.name() + "'");
	}

	/**
	 * Queues a full snapshot of one actor's traits, which replaces every trait the server holds for that actor. Send every
	 * trait the actor has each time, because a trait left out of the newest snapshot is removed. Each call gets its own
	 * UUIDv7 {@code trait_revision}, kept when the request is retried.
	 *
	 * @param actor the actor the traits describe
	 * @param traits the actor's current traits; values follow the rules of {@link Point}, and the key
	 * {@code trait_revision} is reserved
	 * @return true when the snapshot was queued, false when it was refused
	 */
	public boolean traits(Actor actor, Map<String, Object> traits) {
		Objects.requireNonNull(actor, "actor");
		if (closed) {
			refuse(PrismError.Reason.CLOSED, "client is closed, traits of '" + actor.id() + "' dropped", false);
			return false;
		}
		if (serverDeleted()) {
			dropWhileDeleted(false);
			return false;
		}
		Map<String, Object> copied;
		try {
			copied = Point.copyProperties(traits);
		} catch (IllegalArgumentException invalid) {
			refuse(PrismError.Reason.INVALID_POINT, "traits of '" + actor.id() + "' are invalid: " + invalid.getMessage(), false);
			return false;
		}
		if (copied.containsKey(TRAIT_REVISION_KEY)) {
			refuse(PrismError.Reason.INVALID_POINT, "traits of '" + actor.id() + "' must not contain " + TRAIT_REVISION_KEY, false);
			return false;
		}
		Map<String, Object> merged = mergeDefaults(copied);
		if (merged.containsKey(TRAIT_REVISION_KEY)) {
			refuse(PrismError.Reason.INVALID_POINT, "default properties must not contain " + TRAIT_REVISION_KEY, false);
			return false;
		}
		Map<String, Object> withRevision = new LinkedHashMap<>(merged);
		withRevision.put(TRAIT_REVISION_KEY, UuidV7.generate().toString());
		if (withRevision.size() > IngestLimits.MAX_PROPERTIES_PER_EVENT) {
			refuse(PrismError.Reason.INVALID_POINT, "traits of '" + actor.id() + "' have " + withRevision.size()
				+ " properties with the defaults, the limit is " + IngestLimits.MAX_PROPERTIES_PER_EVENT, false);
			return false;
		}
		Point snapshot = new Point(TRAITS_EVENT_NAME, null, Map.of(), actor);
		return enqueue(new QueuedItem(snapshot, withRevision, OffsetDateTime.now(), null, null),"traits of '" + actor.id() + "'");
	}

	/**
	 * Creates the lifecycle of one kind of actor, for example players on a server. The lifecycle sends the join,
	 * heartbeats and quit of each actor through this client, and reads the actor's activity from the source.
	 * {@link #close()} quits every actor the lifecycles still hold before the client stops.
	 *
	 * @param options event names, the protected context, the heartbeat interval, the rejoin grace and presence-only mode
	 * @param activitySource where active time comes from; may be null only when the options are presence-only
	 * @return the lifecycle, already running its heartbeats
	 */
	public ActorLifecycle lifecycle(LifecycleOptions options, ActivitySource activitySource) {
		ActorLifecycle lifecycle = new ActorLifecycle(this::queueEvent, options, activitySource, System::nanoTime);
		lifecycles.add(lifecycle);
		return lifecycle;
	}

	/**
	 * Returns the scheduler that runs collectors: each round collects a snapshot in the background and publishes its
	 * gauges once, as fresh measurements. The scheduler is stopped by {@link #close()}.
	 *
	 * @return the scheduler of this client
	 */
	public CollectorScheduler collectors() {
		return collectors;
	}

	/**
	 * Returns the counter of this name and labels, created on first use. Calls with the same name
	 * and labels share one value; its increase is sent every metrics flush interval. A bad name is
	 * dropped with a warning to the error listener; bad labels throw.
	 *
	 * @param name metric name: letters, digits, {@code _} and {@code .}, not starting with a digit, at most 128 characters
	 * @param labels up to 16 labels, keys up to 128 and values up to 256 characters; null for none
	 * @return the counter
	 */
	public Counter counter(String name, Map<String, String> labels) {
		return metrics.counter(name, labels);
	}

	/**
	 * Same as {@link #counter(String, Map)} without labels.
	 *
	 * @param name metric name
	 * @return the counter
	 */
	public Counter counter(String name) {
		return metrics.counter(name, null);
	}

	/**
	 * Returns the gauge of this name and labels; its last value is sent every metrics flush
	 * interval once it has been set.
	 *
	 * @param name metric name, see {@link #counter(String, Map)}
	 * @param labels label set, see {@link #counter(String, Map)}
	 * @return the gauge
	 */
	public Gauge gauge(String name, Map<String, String> labels) {
		return metrics.gauge(name, labels);
	}

	/**
	 * Same as {@link #gauge(String, Map)} without labels.
	 *
	 * @param name metric name
	 * @return the gauge
	 */
	public Gauge gauge(String name) {
		return metrics.gauge(name, null);
	}

	/**
	 * Returns the histogram of this name and labels; its observations are sent as buckets every
	 * metrics flush interval.
	 *
	 * @param name metric name, see {@link #counter(String, Map)}
	 * @param labels label set, see {@link #counter(String, Map)}
	 * @return the histogram
	 */
	public Histogram histogram(String name, Map<String, String> labels) {
		return metrics.histogram(name, labels);
	}

	/**
	 * Same as {@link #histogram(String, Map)} without labels.
	 *
	 * @param name metric name
	 * @return the histogram
	 */
	public Histogram histogram(String name) {
		return metrics.histogram(name, null);
	}

	/**
	 * Returns a summary of what the client has done so far. {@link #deliveryStats()} has the same figures per events and
	 * metric points.
	 *
	 * @return an immutable snapshot of the counters
	 */
	public PrismStats stats() {
		DeliveryStats delivery = deliveryStats();
		return new PrismStats(delivery.enqueued().total(), delivery.sent().total(), delivery.dropped().total() + delivery.failed().total(),
			failedBatchCount.get(), delivery.retries().total(), queueDepth(), delivery.lastErrorAt());
	}

	/**
	 * Returns the delivery figures, counted separately for events and metric points.
	 *
	 * @return an immutable snapshot
	 */
	public DeliveryStats deliveryStats() {
		ConnectionHealth health = monitor.health();
		DeliveryError lastError = health.lastError();
		return new DeliveryStats(enqueued.snapshot(), queued.snapshot(), inFlight.snapshot(), sent.snapshot(),
			failed.snapshot(), retries.snapshot(), dropped.snapshot(), serverOverflowCount.get(),
			health.lastSuccessAt(), lastError == null ? null : lastError.occurredAt(), lastError, API_VERSION);
	}

	/**
	 * Returns the connection state, the history of the last success and error, and when the next attempt is due.
	 *
	 * @return an immutable snapshot
	 */
	public ConnectionHealth health() {
		return monitor.health();
	}

	/**
	 * Registers a server with Prism in the background. One request is made and not retried; the caller registers again
	 * at startup, after a reload, after a name change, after the proxy links it and about every five minutes. The result also updates
	 * {@link #health()}, and a registration is never counted as analytics.
	 *
	 * @param registration the server's identity and details
	 * @return the outcome, completed when the server answered or the request failed; never completes exceptionally
	 */
	public CompletableFuture<ServerRegistrationResult> registerServer(ServerRegistration registration) {
		Objects.requireNonNull(registration, "registration");
		ServerIdentity identity = registration.identity();
		String registrationUrl = apiClient.getBaseUri() + "/v1/servers/" + identity.id() + "/registration";
		HttpRequest request = HttpRequest.newBuilder(URI.create(registrationUrl))
			.timeout(requestTimeout)
			.header("Authorization", "Bearer " + apiKey)
			.header("Content-Type", "application/json")
			.header("Accept", "application/json")
			.PUT(BodyPublishers.ofString(registrationBody(registration)))
			.build();
		return apiClient.getHttpClient().sendAsync(request, BodyHandlers.ofString())
			.handle((response, failure) -> registrationOutcome(identity, registrationUrl, response, failure));
	}

	/**
	 * Sends everything queued so far, together with the metrics aggregated since the last flush, and waits until it is
	 * done, including retries and any wait for the server to recover. Points queued while waiting are not waited for.
	 *
	 * <p>During an outage this does not wait for the outage to end: it returns as soon as a batch runs out of retries and
	 * is kept for a later send, because the points behind it cannot go out until the server answers again. The kept points
	 * are not lost; they are sent on the next attempt or dropped by {@link #close()}.
	 */
	public void flush() {
		collectMetrics();
		long target = enqueued.snapshot().total();
		lock.lock();
		try {
			long keptBefore = keptCount.get();
			flushRequested = true;
			workerWakeup.signalAll();
			while (settledCount.get() < target && worker.isAlive() && keptBatch == null && keptCount.get() == keptBefore) {
				progress.await(100, TimeUnit.MILLISECONDS);
			}
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
		} finally {
			lock.unlock();
		}
	}

	/**
	 * Stops accepting points, then sends what is queued, waiting at most the close timeout. Points still queued
	 * after that are abandoned and counted as dropped. The returned future completes once the background thread has
	 * stopped. Calling it again returns the same future.
	 *
	 * <p>When the connection is already known to be failing (a transient fault such as an unreachable server or a 503),
	 * close makes one last send without retries: a failed send ends the queue at once, and the points left in it are
	 * dropped. A successful send carries on draining the queue as usual. A failure that starts during a close that began
	 * on a working connection is retried as usual within the close timeout. A batch kept during an outage gets the same
	 * one last send, under the same batch ID.
	 *
	 * @return the future that completes when the client has stopped
	 */
	public synchronized CompletableFuture<Void> closeAsync() {
		if (closeFuture != null) {
			return closeFuture;
		}
		for (ActorLifecycle lifecycle : lifecycles) {
			lifecycle.close();
		}
		collectors.close();
		closed = true;
		metricsScheduler.shutdownNow();
		collectMetrics();
		lock.lock();
		try {
			stopping = true;
			lastTryOnClose = holdsTransientFault();
			workerWakeup.signalAll();
		} finally {
			lock.unlock();
		}
		CompletableFuture<Void> finished = new CompletableFuture<>();
		Thread.ofPlatform().daemon().name("prism-client-close").start(() -> {
			try {
				awaitShutdown();
			} finally {
				finished.complete(null);
			}
		});
		closeFuture = finished;
		return finished;
	}

	/**
	 * Same as {@link #closeAsync()}, but waits for it.
	 */
	@Override
	public void close() {
		closeAsync().join();
	}

	private void awaitShutdown() {
		try {
			worker.join(Math.max(1L, closeTimeout.toMillis()));
			if (worker.isAlive()) {
				worker.interrupt();
				worker.join(Duration.ofSeconds(1));
			}
		} catch (InterruptedException interruptedException) {
			worker.interrupt();
			Thread.currentThread().interrupt();
		}
		abandonQueuedPoints();
		monitor.close();
	}

	private boolean enqueue(QueuedItem item, String description) {
		if (!offer(item)) {
			refuse(PrismError.Reason.QUEUE_FULL, "queue is full, " + description + " dropped", item.isMetric());
			return false;
		}
		if (queue.size() >= maxBatchSize || queue.remainingCapacity() == 0) {
			lock.lock();
			try {
				workerWakeup.signalAll();
			} finally {
				lock.unlock();
			}
		}
		return true;
	}

	private boolean offer(QueuedItem item) {
		if (!queue.offer(item)) {
			return false;
		}
		countItem(enqueued, item, 1);
		countItem(queued, item, 1);
		return true;
	}

	private void refuse(PrismError.Reason reason, String message, boolean metric) {
		dropped.add(metric ? 0 : 1, metric ? 1 : 0);
		report(new PrismError(reason, message, 0, 1, null));
	}

	private static void countItem(DeliveryCounter counter, QueuedItem item, long count) {
		counter.add(item.isMetric() ? 0 : count, item.isMetric() ? count : 0);
	}

	private Map<String, Object> mergeDefaults(Map<String, Object> pointProperties) {
		if (defaultProperties.isEmpty()) {
			return pointProperties;
		}
		Map<String, Object> merged = new LinkedHashMap<>(defaultProperties);
		merged.putAll(pointProperties);
		return merged;
	}

	private void collectMetrics() {
		for (IngestMetric metric : metrics.collect(System.currentTimeMillis())) {
			if (serverDeleted()) {
				dropWhileDeleted(true);
				continue;
			}
			QueuedItem item = new QueuedItem(null, Map.of(), null, null, metric);
			if (!offer(item)) {
				refuse(PrismError.Reason.QUEUE_FULL, "queue is full, metric '" + metric.getName() + "' dropped", true);
			}
		}
	}

	private void requestSend() {
		lock.lock();
		try {
			flushRequested = true;
			workerWakeup.signalAll();
		} finally {
			lock.unlock();
		}
	}

	private int queueDepth() {
		Batch kept = keptBatch;
		return queue.size() + carried.size() + (kept == null ? 0 : kept.size());
	}

	/**
	 * Wakes the worker so it checks the fault deadline against the clock again. Tests move a fake clock past a deadline
	 * and call this instead of waiting out the real wait.
	 */
	void wakeWorker() {
		lock.lock();
		try {
			workerWakeup.signalAll();
		} finally {
			lock.unlock();
		}
	}

	private void runWorker() {
		long flushDeadlineNanos = System.nanoTime() + flushInterval.toNanos();
		try {
			while (true) {
				awaitDue(flushDeadlineNanos);
				boolean resending = keptBatch != null;
				Batch batch = takeBatch();
				boolean lastTryFailed = false;
				if (!batch.isEmpty()) {
					lastTryFailed = !sendBatch(batch, resending) && lastTryOnClose;
				}
				lock.lock();
				try {
					if (queueDepth() == 0) {
						flushRequested = false;
					}
					progress.signalAll();
					if (stopping && (queueDepth() == 0 || lastTryFailed)) {
						return;
					}
				} finally {
					lock.unlock();
				}
				flushDeadlineNanos = System.nanoTime() + flushInterval.toNanos();
			}
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
		}
	}

	/**
	 * Waits until a batch should go out. During a fault with space left in the queue, the wait runs to the monitor's
	 * {@code nextAttemptAt}. During a fault with the queue full, the waiting points cannot move on and a kept batch frees
	 * no space, so the worker does not wait for {@code nextAttemptAt}, which can be minutes away: it tries at once, then at
	 * most once per {@link #FULL_QUEUE_PROBE_INTERVAL}.
	 *
	 * @param flushDeadlineNanos the {@link System#nanoTime()} at which a partial batch is due
	 * @throws InterruptedException when the worker is interrupted while waiting
	 */
	private void awaitDue(long flushDeadlineNanos) throws InterruptedException {
		lock.lock();
		try {
			while (!stopping) {
				int pending = queueDepth();
				long nowNanos = System.nanoTime();
				Instant nextAttemptAt = monitor.nextAttemptAt();
				Instant now = clock.instant();
				if (pending > 0 && nextAttemptAt != null && queue.remainingCapacity() == 0) {
					if (nextSaturationProbeAt == null || !now.isBefore(nextSaturationProbeAt)) {
						nextSaturationProbeAt = now.plus(FULL_QUEUE_PROBE_INTERVAL);
						return;
					}
					workerWakeup.awaitNanos(Duration.between(now, nextSaturationProbeAt).toNanos());
					continue;
				}
				if (pending > 0 && nextAttemptAt != null && now.isBefore(nextAttemptAt)) {
					workerWakeup.awaitNanos(Duration.between(now, nextAttemptAt).toNanos());
					continue;
				}
				boolean due = pending > 0 && (flushRequested || keptBatch != null || pending >= maxBatchSize || nowNanos >= flushDeadlineNanos);
				boolean intervalElapsed = nowNanos >= flushDeadlineNanos;
				if (due || intervalElapsed) {
					return;
				}
				workerWakeup.awaitNanos(flushDeadlineNanos - nowNanos);
			}
		} finally {
			lock.unlock();
		}
	}

	/**
	 * Takes the next batch: carried items first, then the queue, stopping before the item limit or the request byte limit.
	 *
	 * @return the batch, possibly empty
	 */
	private Batch takeBatch() {
		Batch kept = keptBatch;
		if (kept != null) {
			keptBatch = null;
			return kept;
		}
		List<IngestEvent> events = new ArrayList<>();
		List<IngestMetric> metricPoints = new ArrayList<>();
		long requestBytes = ENVELOPE_BYTES;
		int taken = 0;
		while (taken < maxBatchSize) {
			QueuedItem next = carried.pollFirst();
			if (next == null) {
				next = queue.poll();
			}
			if (next == null) {
				break;
			}
			Object wire = next.isMetric() ? next.metric() : toEvent(next);
			long wireBytes = encodedBytes(wire);
			if (taken > 0 && requestBytes + wireBytes > IngestLimits.MAX_REQUEST_BYTES) {
				carried.addFirst(next);
				break;
			}
			requestBytes += wireBytes;
			taken++;
			if (next.isMetric()) {
				metricPoints.add(next.metric());
			} else {
				events.add((IngestEvent) wire);
			}
		}
		return new Batch(UUID.randomUUID(), events, metricPoints);
	}

	private static IngestEvent toEvent(QueuedItem queued) {
		Point point = queued.point();
		IngestEvent event = new IngestEvent()
			.eventName(point.name())
			.timestamp(queued.timestamp())
			.value(point.value())
			.properties(queued.properties().isEmpty() ? null : queued.properties());
		if (queued.clientIp() != null) {
			event.clientIp(queued.clientIp().reveal());
		}
		if (point.actor() != null) {
			event.actorKind(point.actor().kind()).actorId(point.actor().id());
		}
		return event;
	}

	private long encodedBytes(Object wire) {
		try {
			return objectMapper.writeValueAsBytes(wire).length + 1L;
		} catch (JsonProcessingException exception) {
			throw new IllegalStateException("a queued point cannot be encoded", exception);
		}
	}

	private boolean sendBatch(Batch batch, boolean resending) {
		countBatch(inFlight, batch, 1);
		countBatch(queued, batch, -1);
		Delivery outcome = Delivery.FAILED;
		try {
			if (serverDeleted()) {
				dropped.add(batch.events().size(), batch.metrics().size());
				return false;
			}
			outcome = deliver(batch, resending);
			return outcome == Delivery.ACCEPTED;
		} finally {
			countBatch(inFlight, batch, -1);
			if (outcome == Delivery.KEPT) {
				keptBatch = batch;
				keptCount.incrementAndGet();
				countBatch(queued, batch, 1);
			} else {
				settledCount.addAndGet(batch.size());
			}
		}
	}

	private static void countBatch(DeliveryCounter counter, Batch batch, long sign) {
		counter.add(sign * batch.events().size(), sign * batch.metrics().size());
	}

	/**
	 * Sends a batch, retrying temporary failures. When the retries run out during a temporary fault while the client is
	 * open, the batch is kept instead of failed, so the server can still receive it under the same batch ID. A close
	 * never keeps a batch: on a known fault it makes one last try (see {@link #lastTryOnClose}). A resent kept batch gets
	 * one attempt only: it already had its retry round, and a second round would hold the queue for nothing.
	 *
	 * @param batch the batch to send
	 * @param resending whether the batch is a kept one being sent again
	 * @return how the batch ended
	 */
	private Delivery deliver(Batch batch, boolean resending) {
		IngestRequest request = new IngestRequest().batchId(batch.batchId())
			.events(batch.events().isEmpty() ? null : batch.events())
			.metrics(batch.metrics().isEmpty() ? null : batch.metrics());
		for (int attempt = 0; ; attempt++) {
			request.sentAt(OffsetDateTime.now());
			try {
				acceptBatch(batch, ingest(request));
				lastTryOnClose = false;
				return Delivery.ACCEPTED;
			} catch (ApiException exception) {
				if (exception.getCause() instanceof InterruptedException) {
					abandonBatch(batch, exception);
					return Delivery.FAILED;
				}
				int statusCode = exception.getCode();
				String responseBody = exception.getResponseBody();
				ConnectionState state = classify(statusCode, responseBody);
				if (state == ConnectionState.SERVER_DELETED) {
					enterServerDeleted(batch, statusCode, exception);
					return Delivery.FAILED;
				}
				PrismError rejection = new PrismError(PrismError.Reason.BATCH_REJECTED,
					"server rejected the batch with status " + statusCode + " from " + ingestUrl
						+ describeReply(responseBody, contentTypeOf(exception)), statusCode, batch.size(), exception);
				if (state == null) {
					monitor.recordReply();
					lastTryOnClose = false;
					failBatch(batch, rejection);
					return Delivery.FAILED;
				}
				if (DeliveryMonitor.isConfigurationFault(state)) {
					monitor.recordFault(state, deliveryErrorOf(rejection));
					failBatch(batch, rejection);
					return Delivery.FAILED;
				}
				if (!resending && attempt < maxRetries && !lastTryOnClose) {
					monitor.recordRetryingFault(state, deliveryErrorOf(rejection));
					countBatch(retries, batch, 1);
					if (!sleepBeforeRetry(attempt)) {
						abandonBatch(batch, exception);
						return Delivery.FAILED;
					}
					continue;
				}
				PrismError transientError = new PrismError(PrismError.Reason.RETRIES_EXHAUSTED,
					"gave up after " + (attempt + 1) + " attempts", statusCode, batch.size(), exception);
				monitor.recordFault(state, deliveryErrorOf(transientError));
				if (closed) {
					failBatch(batch, transientError);
					return Delivery.FAILED;
				}
				return Delivery.KEPT;
			}
		}
	}

	/**
	 * Posts one ingest request. The body is serialised on every call, so each attempt carries a fresh {@code sent_at}, and
	 * gzip-compressed from {@link RequestCompression#MIN_COMPRESSED_BYTES} up. Runs on the delivery thread only.
	 *
	 * @param request the batch to send
	 * @return the parsed reply of a 2xx answer
	 * @throws ApiException when the server answers with another status, or the request cannot be completed
	 */
	private IngestResponse ingest(IngestRequest request) throws ApiException {
		byte[] body;
		try {
			body = objectMapper.writeValueAsBytes(request);
		} catch (JsonProcessingException exception) {
			throw new ApiException(exception);
		}
		HttpRequest.Builder httpRequest = HttpRequest.newBuilder(URI.create(ingestUrl))
			.timeout(requestTimeout)
			.header("Authorization", "Bearer " + apiKey)
			.header("Content-Type", "application/json")
			.header("Accept", "application/json, application/problem+json");
		if (RequestCompression.shouldCompress(body.length)) {
			body = RequestCompression.gzip(body);
			httpRequest.header("Content-Encoding", "gzip");
		}
		try {
			HttpResponse<InputStream> response = apiClient.getHttpClient()
				.send(httpRequest.POST(BodyPublishers.ofByteArray(body)).build(), BodyHandlers.ofInputStream());
			try (InputStream replyStream = ApiClient.getResponseBody(response)) {
				String reply = replyStream == null ? null : new String(replyStream.readAllBytes(), StandardCharsets.UTF_8);
				int statusCode = response.statusCode();
				if (statusCode / 100 != 2) {
					throw new ApiException(statusCode, "ingest call failed with: " + statusCode + " - "
						+ (reply == null || reply.isEmpty() ? "[no body]" : reply), response.headers(), reply);
				}
				return reply == null || reply.isBlank() ? null : objectMapper.readValue(reply, IngestResponse.class);
			}
		} catch (IOException exception) {
			throw new ApiException(exception);
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new ApiException(exception);
		}
	}

	private void acceptBatch(Batch batch, IngestResponse response) {
		List<RejectedEvent> rejectedEvents = response.getRejected() == null ? List.of() : response.getRejected();
		List<RejectedMetric> rejectedMetrics = response.getRejectedMetrics() == null ? List.of() : response.getRejectedMetrics();
		boolean deletedInReply = rejectedEvents.stream().anyMatch((rejected) -> SERVER_DELETED_CODE.equals(rejected.getCode()))
			|| rejectedMetrics.stream().anyMatch((rejected) -> SERVER_DELETED_CODE.equals(rejected.getCode()));
		if (deletedInReply) {
			enterServerDeleted(batch, 0, null);
			return;
		}
		sent.add(batch.events().size() - rejectedEvents.size(), batch.metrics().size() - rejectedMetrics.size());
		failed.add(rejectedEvents.size(), rejectedMetrics.size());
		Integer overflowedMetrics = response.getOverflowedMetrics();
		if (overflowedMetrics != null) {
			serverOverflowCount.addAndGet(overflowedMetrics);
		}
		monitor.recordAccepted();
		for (RejectedEvent rejected : rejectedEvents) {
			int index = rejected.getIndex() == null ? -1 : rejected.getIndex();
			String name = index >= 0 && index < batch.events().size() ? batch.events().get(index).getEventName() : "unknown";
			report(new PrismError(PrismError.Reason.POINT_REJECTED,
				"point '" + name + "' rejected: " + rejected.getCode() + ": " + rejected.getMessage(), 0, 1, null));
		}
		for (RejectedMetric rejected : rejectedMetrics) {
			int index = rejected.getIndex() == null ? -1 : rejected.getIndex();
			String name = index >= 0 && index < batch.metrics().size() ? batch.metrics().get(index).getName() : "unknown";
			report(new PrismError(PrismError.Reason.POINT_REJECTED,
				"metric '" + name + "' rejected: " + rejected.getCode() + ": " + rejected.getMessage(), 0, 1, null));
		}
	}

	/**
	 * Moves the client to the terminal deleted state, drops the batch that revealed it and reports it once. Points queued
	 * later are dropped without a report of their own, see {@link #dropWhileDeleted(boolean)}.
	 *
	 * @param batch the batch the server refused
	 * @param statusCode HTTP status of the reply, or 0 when the deletion came inside a successful reply
	 * @param cause the exception behind the reply, or null
	 */
	private void enterServerDeleted(Batch batch, int statusCode, Throwable cause) {
		PrismError error = new PrismError(PrismError.Reason.SERVER_DELETED,
			"the server was deleted in Prism, so its ID accepts no data; no more points are sent", statusCode, batch.size(), cause);
		monitor.recordServerDeleted(deliveryErrorOf(error));
		failBatch(batch, error);
	}

	/**
	 * Tells whether the server deleted this server ID. Checked before queuing and before each batch goes out.
	 *
	 * @return true once the monitor holds the deleted state
	 */
	private boolean serverDeleted() {
		return DeliveryMonitor.isTerminal(monitor.health().state());
	}

	/**
	 * Counts a point or metric refused because the server deleted its ID. Not reported again: the deletion itself was
	 * reported once when it was seen, and a report per point would repeat that warning for every point.
	 *
	 * @param metric whether the dropped item is a metric
	 */
	private void dropWhileDeleted(boolean metric) {
		dropped.add(metric ? 0 : 1, metric ? 1 : 0);
	}

	private void failBatch(Batch batch, PrismError error) {
		failed.add(batch.events().size(), batch.metrics().size());
		failedBatchCount.incrementAndGet();
		report(error);
	}

	private void abandonBatch(Batch batch, ApiException exception) {
		dropped.add(batch.events().size(), batch.metrics().size());
		report(new PrismError(PrismError.Reason.CLOSED, "interrupted while sending or waiting to retry", 0, batch.size(), exception));
	}

	private boolean sleepBeforeRetry(int attempt) {
		long maxMillis = maxBackoff.toMillis();
		long delayMillis = Math.min(initialBackoff.toMillis(), maxMillis);
		for (int doubling = 0; doubling < attempt && delayMillis < maxMillis; doubling++) {
			delayMillis = delayMillis > maxMillis / 2 ? maxMillis : delayMillis * 2;
		}
		long jitteredMillis = delayMillis / 2 + ThreadLocalRandom.current().nextLong(delayMillis / 2 + 1);
		long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(jitteredMillis);
		lock.lock();
		try {
			while (!lastTryOnClose) {
				long remainingNanos = deadlineNanos - System.nanoTime();
				if (remainingNanos <= 0) {
					break;
				}
				workerWakeup.awaitNanos(remainingNanos);
			}
			return true;
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
			return false;
		} finally {
			lock.unlock();
		}
	}

	/**
	 * Tells whether the connection is in a transient fault with a next attempt time, the state a retry would wait out.
	 * Configuration faults are not included: they are never retried, so they need no last try.
	 *
	 * @return true when a close started now would find delivery already failing
	 */
	private boolean holdsTransientFault() {
		ConnectionHealth health = monitor.health();
		return health.nextAttemptAt() != null && DeliveryMonitor.isFault(health.state())
			&& !DeliveryMonitor.isConfigurationFault(health.state());
	}

	private void abandonQueuedPoints() {
		Batch kept = keptBatch;
		keptBatch = null;
		List<QueuedItem> abandoned = new ArrayList<>();
		QueuedItem item;
		while ((item = carried.pollFirst()) != null) {
			abandoned.add(item);
		}
		queue.drainTo(abandoned);
		long abandonedEvents = abandoned.stream().filter((queuedItem) -> !queuedItem.isMetric()).count();
		long abandonedMetrics = abandoned.size() - abandonedEvents;
		long events = abandonedEvents + (kept == null ? 0 : kept.events().size());
		long metricPoints = abandonedMetrics + (kept == null ? 0 : kept.metrics().size());
		if (events + metricPoints == 0) {
			return;
		}
		dropped.add(events, metricPoints);
		queued.add(-events, -metricPoints);
		settledCount.addAndGet(events + metricPoints);
		report(new PrismError(PrismError.Reason.CLOSED, "client closed before the points could be sent", 0,
			(int) (events + metricPoints), null));
	}

	private void report(PrismError error) {
		PrismError safe = new PrismError(error.reason(), sanitize(error.message()), error.statusCode(), error.pointCount(), error.cause());
		monitor.recordError(deliveryErrorOf(safe));
		try {
			errorListener.accept(safe);
		} catch (RuntimeException listenerFailure) {
			LOGGER.log(System.Logger.Level.WARNING, "prism error listener failed", listenerFailure);
		}
	}

	private DeliveryError deliveryErrorOf(PrismError error) {
		return new DeliveryError(error.reason(), error.statusCode(), sanitize(error.message()), Instant.now());
	}

	/**
	 * Removes the API key from a message and caps its length, so an error never carries the credential.
	 *
	 * @param message the message to clean
	 * @return the cleaned message
	 */
	private String sanitize(String message) {
		String cleaned = message == null ? "" : message.replace(apiKey, "[redacted]");
		return cleaned.length() > MAX_MESSAGE_LENGTH ? cleaned.substring(0, MAX_MESSAGE_LENGTH) : cleaned;
	}

	/**
	 * Maps a reply to the connection state it means. Connection faults are waited out; any other reply means the server
	 * answered, so the connection works.
	 *
	 * @param statusCode HTTP status, or 0 when no reply arrived
	 * @param responseBody the reply body, or null
	 * @return the fault state, or null for a reply that is not a fault
	 */
	private static ConnectionState classify(int statusCode, String responseBody) {
		if (statusCode == 0) {
			return ConnectionState.UNREACHABLE;
		}
		if (SERVER_DELETED_CODE.equals(problemField(responseBody, "code"))) {
			return ConnectionState.SERVER_DELETED;
		}
		if (statusCode == HTTP_UNAUTHORIZED) {
			return ConnectionState.UNAUTHORIZED;
		}
		if (statusCode == HTTP_FORBIDDEN) {
			return "project_archived".equals(problemField(responseBody, "code")) ? ConnectionState.PROJECT_ARCHIVED : ConnectionState.UNAUTHORIZED;
		}
		if (statusCode == HTTP_NOT_FOUND) {
			return ConnectionState.INVALID_URL;
		}
		if (statusCode == HTTP_TOO_MANY_REQUESTS || statusCode >= 500) {
			return ConnectionState.TEMPORARILY_UNAVAILABLE;
		}
		return null;
	}

	/**
	 * Builds the registration body. Only the fields the server takes are sent, and an absent game version or proxy link
	 * is left out. The instance ID is one per process, so Prism can tell two installations sharing a server ID apart.
	 *
	 * @param registration the registration
	 * @return the JSON body
	 */
	private String registrationBody(ServerRegistration registration) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("name", registration.name());
		body.put("software", registration.software());
		body.put("plugin_version", registration.pluginVersion());
		if (registration.gameVersion() != null) {
			body.put("game_version", registration.gameVersion());
		}
		ServerRegistration.Proxy proxy = registration.proxy();
		if (proxy != null) {
			Map<String, Object> link = new LinkedHashMap<>();
			link.put("id", proxy.id());
			link.put("backend", proxy.backend());
			body.put("proxy", link);
		}
		body.put("instance_id", PROCESS_INSTANCE_ID);
		try {
			return objectMapper.writeValueAsString(body);
		} catch (JsonProcessingException exception) {
			throw new IllegalStateException("a server registration cannot be encoded", exception);
		}
	}

	private ServerRegistrationResult registrationOutcome(ServerIdentity identity, String registrationUrl, HttpResponse<String> response, Throwable failure) {
		if (failure != null) {
			Throwable cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
			DeliveryError error = deliveryErrorOf(new PrismError(PrismError.Reason.REGISTRATION_REJECTED,
				"could not reach " + registrationUrl + ": " + cause.getClass().getSimpleName(), 0, 0, cause));
			monitor.recordFault(ConnectionState.UNREACHABLE, error);
			return new ServerRegistrationResult.Failed(identity, error, null, null);
		}
		int statusCode = response.statusCode();
		String contentType = response.headers().firstValue("Content-Type").orElse(null);
		if (statusCode / 100 == 2) {
			monitor.recordReply();
			return new ServerRegistrationResult.Registered(identity, Instant.now());
		}
		DeliveryError error = deliveryErrorOf(new PrismError(PrismError.Reason.REGISTRATION_REJECTED,
			"server refused the registration with status " + statusCode + " from " + registrationUrl + describeReply(response.body(), contentType),
			statusCode, 0, null));
		ConnectionState state = classify(statusCode, response.body());
		if (state == null) {
			monitor.recordReply();
		} else if (state == ConnectionState.SERVER_DELETED) {
			monitor.recordServerDeleted(error);
		} else {
			monitor.recordFault(state, error);
		}
		return new ServerRegistrationResult.Failed(identity, error,
			cappedProblemField(response.body(), "code"), cappedProblemField(response.body(), "detail"));
	}

	/**
	 * Reads a problem+json text field of a reply and cleans it like every other message the client reports.
	 *
	 * @param responseBody the reply body, or null
	 * @param field the field name
	 * @return the sanitized text, or null when the reply has no such text field
	 */
	private String cappedProblemField(String responseBody, String field) {
		String value = problemField(responseBody, field);
		return value == null ? null : sanitize(value);
	}

	private static String contentTypeOf(ApiException exception) {
		return exception.getResponseHeaders() == null ? null : exception.getResponseHeaders().firstValue("Content-Type").orElse(null);
	}

	/**
	 * Describes a reply so a failure says why the server refused: the problem+json {@code code} and {@code detail} when the body has
	 * them, otherwise the content type and the start of the body, so a reply from a proxy or firewall is still identifiable. A reply
	 * without a problem+json {@code code} gets a hint that the configured endpoint URL is probably wrong.
	 *
	 * @param responseBody the reply body, or null
	 * @param contentType the content type of the reply, or null
	 * @return text to append to the status and URL, starting with {@code ": "} or {@code " ("}
	 */
	private static String describeReply(String responseBody, String contentType) {
		StringBuilder description = new StringBuilder();
		if (responseBody != null && !responseBody.isBlank()) {
			for (String field : List.of("code", "detail")) {
				String value = problemField(responseBody, field);
				if (value != null && !value.isEmpty()) {
					description.append(": ").append(value);
				}
			}
		}
		if (!description.isEmpty()) {
			return description.toString();
		}
		description.append(" (content type: ").append(contentType == null ? "none" : contentType).append(")");
		if (responseBody == null || responseBody.isBlank()) {
			description.append(": empty body");
		} else {
			String trimmed = responseBody.strip();
			description.append(": ").append(trimmed.length() > MAX_BODY_EXCERPT ? trimmed.substring(0, MAX_BODY_EXCERPT) + "..." : trimmed);
		}
		return description.append(NOT_PRISM_HINT).toString();
	}

	/**
	 * Reads one text field of a JSON body.
	 *
	 * @param responseBody the body, or null
	 * @param field the field name
	 * @return the text, or null when the body is not JSON or the field is missing or not text
	 */
	private static String problemField(String responseBody, String field) {
		if (responseBody == null || responseBody.isBlank()) {
			return null;
		}
		try {
			JsonNode problem = PROBLEM_MAPPER.readTree(responseBody);
			JsonNode value = problem == null ? null : problem.get(field);
			return value != null && value.isTextual() ? value.asText() : null;
		} catch (IOException notJson) {
			return null;
		}
	}

	/**
	 * A batch ready to send: events and metric points, in the order they were queued.
	 *
	 * @param batchId the ID sent with every attempt, so a resend of a kept batch is deduplicated by the server
	 * @param events the events
	 * @param metrics the metric points
	 */
	private record Batch(UUID batchId, List<IngestEvent> events, List<IngestMetric> metrics) {

		int size() {
			return events.size() + metrics.size();
		}

		boolean isEmpty() {
			return size() == 0;
		}
	}

	/**
	 * How one batch ended a send. {@code KEPT} means the batch is not settled: it is queued again and sent first later.
	 */
	private enum Delivery {
		ACCEPTED,
		FAILED,
		KEPT
	}

	/**
	 * One item waiting in the queue: a point with its merged properties, time and optional player address, or an
	 * aggregated metric point. The address is kept only here, and is dropped with the item once it has been sent or refused.
	 *
	 * @param point the point, or null for a metric
	 * @param properties the point's properties with the defaults merged in
	 * @param timestamp when the point was queued, or null for a metric
	 * @param clientIp the player's address, or null when the point has none
	 * @param metric the metric point, or null for an event
	 */
	private record QueuedItem(Point point, Map<String, Object> properties, OffsetDateTime timestamp, ClientIp clientIp, IngestMetric metric) {

		boolean isMetric() {
			return metric != null;
		}
	}

	/** Builds {@link PrismClient} instances with custom options. */
	public static final class Builder {

		private String baseUrl;
		private String apiKey;
		private Duration flushInterval = Duration.ofSeconds(5);
		private int maxBatchSize = IngestLimits.MAX_EVENTS_PER_BATCH;
		private int maxQueueSize = 10_000;
		private Duration requestTimeout = Duration.ofSeconds(10);
		private int maxRetries = 5;
		private Duration initialBackoff = Duration.ofMillis(500);
		private Duration maxBackoff = Duration.ofSeconds(30);
		private Duration closeTimeout = Duration.ofSeconds(10);
		private Duration metricsFlushInterval = Duration.ofSeconds(10);
		private int maxSeriesPerMetric = 1000;
		private Map<String, Object> defaultProperties = Map.of();
		private Map<String, String> defaultLabels = Map.of();
		private Consumer<PrismError> errorListener = (error) ->
			LOGGER.log(System.Logger.Level.WARNING, "prism: {0} ({1})", error.message(), error.reason());
		private ConnectionHealthListener healthListener = (health) -> { };

		private Builder() {
		}

		/**
		 * @param baseUrl API base URL, for example {@code https://prism.example.com/api}
		 * @throws IllegalArgumentException when the URL is not an absolute http or https URL
		 */
		public Builder baseUrl(String baseUrl) {
			Objects.requireNonNull(baseUrl, "baseUrl");
			URI uri;
			try {
				uri = URI.create(baseUrl);
			} catch (IllegalArgumentException exception) {
				throw new IllegalArgumentException("baseUrl must be an absolute http or https URL", exception);
			}
			String scheme = uri.getScheme();
			if (!uri.isAbsolute() || uri.getHost() == null || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
				throw new IllegalArgumentException("baseUrl must be an absolute http or https URL");
			}
			this.baseUrl = baseUrl;
			return this;
		}

		/**
		 * @param apiKey project API key
		 * @throws IllegalArgumentException when the key is blank
		 */
		public Builder apiKey(String apiKey) {
			Objects.requireNonNull(apiKey, "apiKey");
			if (apiKey.isBlank()) {
				throw new IllegalArgumentException("apiKey must not be blank");
			}
			this.apiKey = apiKey;
			return this;
		}

		/**
		 * @param flushInterval how long points wait before they are sent; default 5 seconds
		 * @throws IllegalArgumentException when the interval is not longer than zero
		 */
		public Builder flushInterval(Duration flushInterval) {
			this.flushInterval = requirePositive(flushInterval, "flushInterval");
			return this;
		}

		/**
		 * @param maxBatchSize points per request, 1 to 500; a full batch is sent right away; default 500
		 * @throws IllegalArgumentException when the size is outside 1 to 500
		 */
		public Builder maxBatchSize(int maxBatchSize) {
			if (maxBatchSize < 1 || maxBatchSize > IngestLimits.MAX_EVENTS_PER_BATCH) {
				throw new IllegalArgumentException("maxBatchSize must be between 1 and " + IngestLimits.MAX_EVENTS_PER_BATCH);
			}
			this.maxBatchSize = maxBatchSize;
			return this;
		}

		/**
		 * @param maxQueueSize points kept while waiting to be sent; new points are dropped beyond it; default 10000
		 * @throws IllegalArgumentException when the size is below 1
		 */
		public Builder maxQueueSize(int maxQueueSize) {
			if (maxQueueSize < 1) {
				throw new IllegalArgumentException("maxQueueSize must be at least 1");
			}
			this.maxQueueSize = maxQueueSize;
			return this;
		}

		/**
		 * @param requestTimeout connect and response timeout of one request; default 10 seconds
		 * @throws IllegalArgumentException when the timeout is not longer than zero
		 */
		public Builder requestTimeout(Duration requestTimeout) {
			this.requestTimeout = requirePositive(requestTimeout, "requestTimeout");
			return this;
		}

		/**
		 * @param maxRetries how often a batch is retried in a row after a temporary failure before it is kept until the server
		 *     answers again; default 5
		 * @throws IllegalArgumentException when the value is negative
		 */
		public Builder maxRetries(int maxRetries) {
			if (maxRetries < 0) {
				throw new IllegalArgumentException("maxRetries must not be negative");
			}
			this.maxRetries = maxRetries;
			return this;
		}

		/**
		 * @param initialBackoff wait before the first retry, doubled on every retry; default 500 milliseconds
		 * @param maxBackoff longest wait between retries; default 30 seconds
		 * @throws IllegalArgumentException when the initial backoff is negative or the maximum is shorter than the initial backoff
		 */
		public Builder backoff(Duration initialBackoff, Duration maxBackoff) {
			Objects.requireNonNull(initialBackoff, "initialBackoff");
			Objects.requireNonNull(maxBackoff, "maxBackoff");
			if (initialBackoff.isNegative()) {
				throw new IllegalArgumentException("initialBackoff must not be negative");
			}
			if (maxBackoff.compareTo(initialBackoff) < 0) {
				throw new IllegalArgumentException("maxBackoff must not be shorter than initialBackoff");
			}
			this.initialBackoff = initialBackoff;
			this.maxBackoff = maxBackoff;
			return this;
		}

		/**
		 * @param closeTimeout longest time {@link PrismClient#close()} waits for queued points; default 10 seconds
		 * @throws IllegalArgumentException when the timeout is not longer than zero
		 */
		public Builder closeTimeout(Duration closeTimeout) {
			this.closeTimeout = requirePositive(closeTimeout, "closeTimeout");
			return this;
		}

		/**
		 * Rejects a null duration and one that is not longer than zero, since such a timeout or interval would spin the worker.
		 *
		 * @param duration the duration to check
		 * @param name the setting name used in the message
		 * @return the duration
		 * @throws IllegalArgumentException when the duration is not longer than zero
		 */
		private static Duration requirePositive(Duration duration, String name) {
			Objects.requireNonNull(duration, name);
			if (duration.isNegative() || duration.isZero()) {
				throw new IllegalArgumentException(name + " must be longer than zero");
			}
			return duration;
		}

		/**
		 * @param metricsFlushInterval how often aggregated metrics are turned into points; default 10 seconds
		 * @throws IllegalArgumentException when the interval is shorter than one millisecond
		 */
		public Builder metricsFlushInterval(Duration metricsFlushInterval) {
			Objects.requireNonNull(metricsFlushInterval, "metricsFlushInterval");
			if (metricsFlushInterval.toMillis() < 1) {
				throw new IllegalArgumentException("metricsFlushInterval must be at least 1 millisecond");
			}
			this.metricsFlushInterval = metricsFlushInterval;
			return this;
		}

		/**
		 * @param maxSeriesPerMetric label sets kept per metric; further ones are merged into the labels {@code {"__overflow__":"true"}}; default 1000
		 * @throws IllegalArgumentException when the value is below 1
		 */
		public Builder maxSeriesPerMetric(int maxSeriesPerMetric) {
			if (maxSeriesPerMetric < 1) {
				throw new IllegalArgumentException("maxSeriesPerMetric must be at least 1");
			}
			this.maxSeriesPerMetric = maxSeriesPerMetric;
			return this;
		}

		/**
		 * Properties added to every point when it is queued. A property of the point with the same
		 * key replaces the default. They count towards the 64 property limit of each point.
		 *
		 * @param defaultProperties properties in the same format as {@link Point}; copied, so later changes to the map have no effect
		 * @throws IllegalArgumentException when a key or value is invalid or there are more than 64 entries
		 */
		public Builder defaultProperties(Map<String, Object> defaultProperties) {
			this.defaultProperties = Point.copyProperties(Objects.requireNonNull(defaultProperties, "defaultProperties"));
			return this;
		}

		/**
		 * Labels added to every metric series, counted towards the 16 label limit. A call cannot change their value:
		 * a different value given for the same key makes the metric call throw. The key {@code __overflow__} is reserved.
		 *
		 * @param defaultLabels labels in the same format as the labels of a metric; copied, so later changes to the map have no effect
		 * @throws IllegalArgumentException when a key or value is invalid, a key is reserved or there are more than 16 labels
		 */
		public Builder defaultLabels(Map<String, String> defaultLabels) {
			Objects.requireNonNull(defaultLabels, "defaultLabels");
			this.defaultLabels = MetricRegistry.checkLabels("defaultLabels", defaultLabels);
			return this;
		}

		/**
		 * @param errorListener called when points are lost, from the background thread or from the thread calling queuePoint; the default logs a warning
		 */
		public Builder errorListener(Consumer<PrismError> errorListener) {
			this.errorListener = Objects.requireNonNull(errorListener, "errorListener");
			return this;
		}

		/**
		 * @param healthListener called on every change of the connection state, on a thread of its own; the default does nothing
		 */
		public Builder healthListener(ConnectionHealthListener healthListener) {
			this.healthListener = Objects.requireNonNull(healthListener, "healthListener");
			return this;
		}

		/**
		 * @return the configured client, already running
		 * @throws NullPointerException when the base URL or API key was never set
		 */
		public PrismClient build() {
			return new PrismClient(this, Clock.systemUTC());
		}
	}
}
