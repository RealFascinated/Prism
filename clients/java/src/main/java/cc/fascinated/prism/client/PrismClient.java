package cc.fascinated.prism.client;

import cc.fascinated.prism.client.generated.ApiClient;
import cc.fascinated.prism.client.generated.ApiException;
import cc.fascinated.prism.client.generated.api.IngestControllerApi;
import cc.fascinated.prism.client.generated.model.IngestEvent;
import cc.fascinated.prism.client.generated.model.IngestMetric;
import cc.fascinated.prism.client.generated.model.IngestRequest;
import cc.fascinated.prism.client.generated.model.IngestResponse;
import cc.fascinated.prism.client.generated.model.RejectedEvent;
import cc.fascinated.prism.client.generated.model.RejectedMetric;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Records points to a Prism server in the background.
 *
 * <p>{@link #queuePoint(Point)} returns immediately, never throws and is safe to call from any thread. A single
 * daemon thread sends the queued points in batches, every flush interval or as soon as a full batch
 * is waiting, and retries temporary failures. Problems that lose points are reported to the error
 * listener instead of being thrown.
 *
 * <pre>{@code
 * try (PrismClient prismClient = new PrismClient("https://prism.example.com", "api key")) {
 *     prismClient.queuePoint(new Point("name", 1.5, Map.of("property1", "value1")));
 * }
 * }</pre>
 *
 * <p>The classes in the {@code generated} package are internal and not part of the API of this client.
 */
public final class PrismClient implements AutoCloseable {

	private static final String NOT_PRISM_HINT = " - this does not look like a Prism ingest response; check the configured endpoint URL";
	private static final ObjectMapper PROBLEM_MAPPER = new ObjectMapper();
	private static final int MAX_BODY_EXCERPT = 300;
	private static final System.Logger LOGGER = System.getLogger(PrismClient.class.getName());

	private final IngestControllerApi ingestApi;
	private final String ingestUrl;
	private final Duration flushInterval;
	private final int maxBatchSize;
	private final int maxRetries;
	private final Duration initialBackoff;
	private final Duration maxBackoff;
	private final Duration closeTimeout;
	private final Consumer<PrismError> errorListener;
	private final Map<String, Object> defaultProperties;
	private final LinkedBlockingQueue<QueuedPoint> queue;
	private final AtomicLong enqueuedCount = new AtomicLong();
	private final AtomicLong processedCount = new AtomicLong();
	private final AtomicLong sentCount = new AtomicLong();
	private final AtomicLong droppedCount = new AtomicLong();
	private final AtomicLong failedBatchCount = new AtomicLong();
	private final AtomicLong retryCount = new AtomicLong();
	private final AtomicReference<Instant> lastErrorAt = new AtomicReference<>();
	private final ReentrantLock lock = new ReentrantLock();
	private final Condition workerWakeup = lock.newCondition();
	private final Condition progress = lock.newCondition();
	private final Thread worker;
	private final MetricRegistry metrics;
	private final ScheduledExecutorService metricsScheduler;
	private boolean flushRequested;
	private boolean stopping;
	private volatile boolean closed;

	/**
	 * Creates a client with the default options.
	 *
	 * @param baseUrl API base URL, for example {@code https://prism.example.com/api}
	 * @param apiKey project API key
	 */
	public PrismClient(String baseUrl, String apiKey) {
		this(new Builder().baseUrl(baseUrl).apiKey(apiKey));
	}

	private PrismClient(Builder builder) {
		String baseUrl = Objects.requireNonNull(builder.baseUrl, "baseUrl");
		String apiKey = Objects.requireNonNull(builder.apiKey, "apiKey");
		ApiClient apiClient = new ApiClient();
		apiClient.updateBaseUri(baseUrl);
		apiClient.setReadTimeout(builder.requestTimeout);
		apiClient.setConnectTimeout(builder.requestTimeout);
		apiClient.setRequestInterceptor((request) -> request.header("Authorization", "Bearer " + apiKey));
		this.ingestApi = new IngestControllerApi(apiClient);
		this.ingestUrl = apiClient.getBaseUri() + "/v1/ingest";
		this.flushInterval = builder.flushInterval;
		this.maxBatchSize = builder.maxBatchSize;
		this.maxRetries = builder.maxRetries;
		this.initialBackoff = builder.initialBackoff;
		this.maxBackoff = builder.maxBackoff;
		this.closeTimeout = builder.closeTimeout;
		this.errorListener = builder.errorListener;
		this.defaultProperties = builder.defaultProperties;
		this.queue = new LinkedBlockingQueue<>(builder.maxQueueSize);
		this.metrics = new MetricRegistry(builder.maxSeriesPerMetric, (reason, message, metricName) ->
			report(new PrismError(reason, message, 0, 0, null)), System.currentTimeMillis());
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
	 * when the point is null or has more than 64 properties once the defaults are added.
	 *
	 * @param point the point to record
	 * @return true when the point was queued, false when it was dropped
	 */
	public boolean queuePoint(Point point) {
		if (point == null) {
			report(new PrismError(PrismError.Reason.INVALID_POINT, "point is null", 0, 1, null));
			return false;
		}
		if (closed) {
			report(new PrismError(PrismError.Reason.CLOSED, "client is closed, point '" + point.name() + "' dropped", 0, 1, null));
			return false;
		}
		Map<String, Object> properties = mergeDefaults(point.properties());
		if (properties.size() > IngestLimits.MAX_PROPERTIES_PER_EVENT) {
			report(new PrismError(PrismError.Reason.INVALID_POINT,
				"point '" + point.name() + "' has " + properties.size() + " properties with the defaults, the limit is "
					+ IngestLimits.MAX_PROPERTIES_PER_EVENT, 0, 1, null));
			return false;
		}
		if (!queue.offer(new QueuedPoint(point, properties, OffsetDateTime.now(), null))) {
			report(new PrismError(PrismError.Reason.QUEUE_FULL, "queue is full, point '" + point.name() + "' dropped", 0, 1, null));
			return false;
		}
		enqueuedCount.incrementAndGet();
		if (queue.size() >= maxBatchSize) {
			lock.lock();
			try {
				workerWakeup.signalAll();
			} finally {
				lock.unlock();
			}
		}
		return true;
	}

	/**
	 * Returns the counter of this name and labels, created on first use. Calls with the same name
	 * and labels share one value; its increase is sent every metrics flush interval. A bad name or
	 * label is dropped with a warning to the error listener instead of throwing.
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
	 * Returns what the client has done so far.
	 *
	 * @return an immutable snapshot of the counters
	 */
	public PrismStats stats() {
		return new PrismStats(enqueuedCount.get(), sentCount.get(), droppedCount.get(), failedBatchCount.get(),
			retryCount.get(), queue.size(), lastErrorAt.get());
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
			if (queue.offer(new QueuedPoint(null, Map.of(), null, metric))) {
				enqueuedCount.incrementAndGet();
			} else {
				report(new PrismError(PrismError.Reason.QUEUE_FULL, "queue is full, metric '" + metric.getName() + "' dropped", 0, 1, null));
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

	/**
	 * Sends everything queued so far, together with the metrics aggregated since the last flush,
	 * and waits until it is done, including retries. Points queued while waiting are not waited for.
	 */
	public void flush() {
		collectMetrics();
		long target = enqueuedCount.get();
		lock.lock();
		try {
			flushRequested = true;
			workerWakeup.signalAll();
			while (processedCount.get() < target && worker.isAlive()) {
				progress.await(100, TimeUnit.MILLISECONDS);
			}
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
		} finally {
			lock.unlock();
		}
	}

	/**
	 * Sends what is queued, waiting at most the configured close timeout, then stops the background
	 * thread. Points that could not be sent in time are reported to the error listener. Calling it
	 * again does nothing.
	 */
	@Override
	public void close() {
		if (closed) {
			return;
		}
		closed = true;
		metricsScheduler.shutdownNow();
		collectMetrics();
		lock.lock();
		try {
			stopping = true;
			workerWakeup.signalAll();
		} finally {
			lock.unlock();
		}
		try {
			worker.join(closeTimeout);
			if (worker.isAlive()) {
				worker.interrupt();
				worker.join(Duration.ofSeconds(1));
			}
		} catch (InterruptedException interruptedException) {
			worker.interrupt();
			Thread.currentThread().interrupt();
		}
		abandonQueuedPoints();
	}

	private void runWorker() {
		long deadline = System.nanoTime() + flushInterval.toNanos();
		try {
			while (!Thread.currentThread().isInterrupted()) {
				lock.lock();
				try {
					while (!stopping && !flushRequested && queue.size() < maxBatchSize) {
						long remaining = deadline - System.nanoTime();
						if (remaining <= 0) {
							break;
						}
						workerWakeup.awaitNanos(remaining);
					}
				} finally {
					lock.unlock();
				}
				List<QueuedPoint> batch = new ArrayList<>(maxBatchSize);
				queue.drainTo(batch, maxBatchSize);
				if (!batch.isEmpty()) {
					try {
						sendBatch(batch);
					} finally {
						processedCount.addAndGet(batch.size());
					}
				}
				lock.lock();
				try {
					if (queue.isEmpty()) {
						flushRequested = false;
						if (stopping) {
							return;
						}
					}
					progress.signalAll();
				} finally {
					lock.unlock();
				}
				deadline = System.nanoTime() + flushInterval.toNanos();
			}
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
		}
	}

	private void sendBatch(List<QueuedPoint> batch) {
		List<IngestEvent> events = new ArrayList<>(batch.size());
		List<QueuedPoint> eventItems = new ArrayList<>(batch.size());
		List<IngestMetric> metricPoints = new ArrayList<>();
		for (QueuedPoint queued : batch) {
			if (queued.metric() != null) {
				metricPoints.add(queued.metric());
				continue;
			}
			eventItems.add(queued);
			Point point = queued.point();
			events.add(new IngestEvent()
				.eventName(point.name())
				.timestamp(queued.timestamp())
				.value(point.value())
				.actorId(point.actorId())
				.properties(queued.properties().isEmpty() ? null : queued.properties()));
		}
		IngestRequest request = new IngestRequest().batchId(UUID.randomUUID()).events(events).metrics(metricPoints.isEmpty() ? null : metricPoints);
		for (int attempt = 0; ; attempt++) {
			request.sentAt(OffsetDateTime.now());
			try {
				IngestResponse response = ingestApi.ingest(request);
				int rejectedCount = response == null ? 0 : sizeOf(response.getRejected()) + sizeOf(response.getRejectedMetrics());
				sentCount.addAndGet(Math.max(0, batch.size() - rejectedCount));
				reportRejected(eventItems, metricPoints, response);
				return;
			} catch (ApiException exception) {
				if (exception.getCause() instanceof InterruptedException) {
					failedBatchCount.incrementAndGet();
					report(new PrismError(PrismError.Reason.CLOSED, "interrupted while sending", 0, batch.size(), exception));
					return;
				}
				int statusCode = exception.getCode();
				if (!isRetryable(statusCode)) {
					failedBatchCount.incrementAndGet();
					report(new PrismError(PrismError.Reason.BATCH_REJECTED, "server rejected the batch with status " + statusCode + " from " + ingestUrl + describeProblem(exception), statusCode, batch.size(), exception));
					return;
				}
				if (attempt >= maxRetries) {
					failedBatchCount.incrementAndGet();
					report(new PrismError(PrismError.Reason.RETRIES_EXHAUSTED, "gave up after " + (attempt + 1) + " attempts", statusCode, batch.size(), exception));
					return;
				}
				retryCount.incrementAndGet();
				if (!sleepBeforeRetry(attempt)) {
					failedBatchCount.incrementAndGet();
					report(new PrismError(PrismError.Reason.CLOSED, "interrupted while waiting to retry", statusCode, batch.size(), exception));
					return;
				}
			}
		}
	}

	/**
	 * Describes a failed response so the reported error says why the server refused the batch: the problem+json
	 * {@code code} and {@code detail} when the body has them, otherwise the response content type and the start of the
	 * body, so a reply from a proxy or firewall is still identifiable. A reply without a problem+json {@code code} gets
	 * a hint that the configured endpoint URL is probably wrong.
	 *
	 * @param exception the failed call
	 * @return text to append to the status and URL, starting with {@code ": "} or {@code " ("}
	 */
	private static String describeProblem(ApiException exception) {
		StringBuilder description = new StringBuilder();
		String responseBody = exception.getResponseBody();
		if (responseBody != null && !responseBody.isBlank()) {
			try {
				JsonNode problem = PROBLEM_MAPPER.readTree(responseBody);
				for (String field : List.of("code", "detail")) {
					JsonNode value = problem == null ? null : problem.get(field);
					if (value != null && value.isTextual() && !value.asText().isEmpty()) {
						description.append(": ").append(value.asText());
					}
				}
			} catch (IOException ioException) {
				// not JSON; the raw body is reported below
			}
		}
		if (!description.isEmpty()) {
			return description.toString();
		}
		String contentType = exception.getResponseHeaders() == null ? null
			: exception.getResponseHeaders().firstValue("Content-Type").orElse(null);
		description.append(" (content type: ").append(contentType == null ? "none" : contentType).append(")");
		if (responseBody == null || responseBody.isBlank()) {
			description.append(": empty body");
		} else {
			String trimmed = responseBody.strip();
			description.append(": ").append(trimmed.length() > MAX_BODY_EXCERPT
				? trimmed.substring(0, MAX_BODY_EXCERPT) + "..." : trimmed);
		}
		return description.append(NOT_PRISM_HINT).toString();
	}

	private static boolean isRetryable(int statusCode) {
		return statusCode == 0 || statusCode == 429 || statusCode >= 500;
	}

	private boolean sleepBeforeRetry(int attempt) {
		long cappedMillis = Math.min(maxBackoff.toMillis(), initialBackoff.toMillis() << Math.min(attempt, 20));
		long jitteredMillis = cappedMillis / 2 + ThreadLocalRandom.current().nextLong(cappedMillis / 2 + 1);
		try {
			Thread.sleep(jitteredMillis);
			return true;
		} catch (InterruptedException interruptedException) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	private static int sizeOf(List<?> items) {
		return items == null ? 0 : items.size();
	}

	private void reportRejected(List<QueuedPoint> eventItems, List<IngestMetric> metricItems, IngestResponse response) {
		if (response == null) {
			return;
		}
		if (response.getRejected() != null) {
			for (RejectedEvent rejected : response.getRejected()) {
				Integer index = rejected.getIndex();
				String name = index != null && index >= 0 && index < eventItems.size() ? eventItems.get(index).point().name() : "unknown";
				report(new PrismError(PrismError.Reason.POINT_REJECTED,
					"point '" + name + "' rejected: " + rejected.getCode() + ": " + rejected.getMessage(), 0, 1, null));
			}
		}
		if (response.getRejectedMetrics() != null) {
			for (RejectedMetric rejected : response.getRejectedMetrics()) {
				Integer index = rejected.getIndex();
				String name = index != null && index >= 0 && index < metricItems.size() ? metricItems.get(index).getName() : "unknown";
				report(new PrismError(PrismError.Reason.POINT_REJECTED,
					"metric '" + name + "' rejected: " + rejected.getCode() + ": " + rejected.getMessage(), 0, 1, null));
			}
		}
	}

	private void abandonQueuedPoints() {
		List<QueuedPoint> abandoned = new ArrayList<>();
		queue.drainTo(abandoned);
		if (!abandoned.isEmpty()) {
			processedCount.addAndGet(abandoned.size());
			report(new PrismError(PrismError.Reason.CLOSED, "client closed before the points could be sent", 0, abandoned.size(), null));
		}
	}

	private void report(PrismError error) {
		droppedCount.addAndGet(error.pointCount());
		lastErrorAt.set(Instant.now());
		try {
			errorListener.accept(error);
		} catch (RuntimeException listenerFailure) {
			LOGGER.log(System.Logger.Level.WARNING, "prism error listener failed", listenerFailure);
		}
	}

	private record QueuedPoint(Point point, Map<String, Object> properties, OffsetDateTime timestamp, IngestMetric metric) {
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
		private Consumer<PrismError> errorListener = (error) ->
			LOGGER.log(System.Logger.Level.WARNING, "prism: {0} ({1})", error.message(), error.reason());

		private Builder() {
		}

		/**
		 * @param baseUrl API base URL, for example {@code https://prism.example.com/api}
		 * @return this builder
		 */
		public Builder baseUrl(String baseUrl) {
			this.baseUrl = baseUrl;
			return this;
		}

		/**
		 * @param apiKey project API key
		 * @return this builder
		 */
		public Builder apiKey(String apiKey) {
			this.apiKey = apiKey;
			return this;
		}

		/**
		 * @param flushInterval how long points wait before they are sent; default 5 seconds
		 * @return this builder
		 */
		public Builder flushInterval(Duration flushInterval) {
			this.flushInterval = Objects.requireNonNull(flushInterval, "flushInterval");
			return this;
		}

		/**
		 * @param maxBatchSize points per request, 1 to 500; a full batch is sent right away; default 500
		 * @return this builder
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
		 * @return this builder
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
		 * @return this builder
		 */
		public Builder requestTimeout(Duration requestTimeout) {
			this.requestTimeout = Objects.requireNonNull(requestTimeout, "requestTimeout");
			return this;
		}

		/**
		 * @param maxRetries how often a failed batch is retried; default 5
		 * @return this builder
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
		 * @return this builder
		 */
		public Builder backoff(Duration initialBackoff, Duration maxBackoff) {
			this.initialBackoff = Objects.requireNonNull(initialBackoff, "initialBackoff");
			this.maxBackoff = Objects.requireNonNull(maxBackoff, "maxBackoff");
			return this;
		}

		/**
		 * @param closeTimeout longest time {@link PrismClient#close()} waits for queued points; default 10 seconds
		 * @return this builder
		 */
		public Builder closeTimeout(Duration closeTimeout) {
			this.closeTimeout = Objects.requireNonNull(closeTimeout, "closeTimeout");
			return this;
		}

		/**
		 * @param metricsFlushInterval how often aggregated metrics are turned into points; default 10 seconds
		 * @return this builder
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
		 * @return this builder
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
		 * @return this builder
		 * @throws IllegalArgumentException when a key or value is invalid or there are more than 64 entries
		 */
		public Builder defaultProperties(Map<String, Object> defaultProperties) {
			this.defaultProperties = Point.copyProperties(Objects.requireNonNull(defaultProperties, "defaultProperties"));
			return this;
		}

		/**
		 * @param errorListener called when points are lost, from the background thread or from the thread calling queuePoint; the default logs a warning
		 * @return this builder
		 */
		public Builder errorListener(Consumer<PrismError> errorListener) {
			this.errorListener = Objects.requireNonNull(errorListener, "errorListener");
			return this;
		}

		/**
		 * @return the configured client, already running
		 * @throws NullPointerException when the base URL or API key is missing
		 */
		public PrismClient build() {
			return new PrismClient(this);
		}
	}
}
