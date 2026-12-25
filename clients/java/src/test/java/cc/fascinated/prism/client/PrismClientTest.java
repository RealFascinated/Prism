package cc.fascinated.prism.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import cc.fascinated.prism.client.delivery.ConnectionState;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static cc.fascinated.prism.client.Await.awaitTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrismClientTest {

	private record ReceivedRequest(String authorization, String path, String contentEncoding, int wireBytes, JsonNode body, Instant clockAt) {
	}

	private final ObjectMapper objectMapper = new ObjectMapper();
	private final List<ReceivedRequest> requests = new CopyOnWriteArrayList<>();
	private final ConcurrentLinkedQueue<Integer> scriptedStatuses = new ConcurrentLinkedQueue<>();
	private final List<PrismError> errors = new CopyOnWriteArrayList<>();
	private final List<PrismClient> clients = new CopyOnWriteArrayList<>();
	private volatile String responseBody = "{\"accepted\":1,\"rejected\":[]}";
	private volatile String errorBody = "{\"code\":\"error\"}";
	private volatile String errorContentType = "application/json";
	private volatile long responseDelayMillis;
	private final AtomicReference<Instant> clockNow = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
	private final Clock clock = new Clock() {
		@Override
		public ZoneOffset getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return clockNow.get();
		}
	};
	private HttpServer server;

	@BeforeEach
	void startServer() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", (exchange) -> {
			byte[] wireBody = exchange.getRequestBody().readAllBytes();
			requests.add(new ReceivedRequest(
				exchange.getRequestHeaders().getFirst("Authorization"),
				exchange.getRequestURI().getPath() + " " + exchange.getRequestMethod(),
				exchange.getRequestHeaders().getFirst("Content-Encoding"),
				wireBody.length,
				objectMapper.readTree(IngestBodies.inflate(exchange, wireBody)),
				clockNow.get()));
			if (responseDelayMillis > 0) {
				try {
					Thread.sleep(responseDelayMillis);
				} catch (InterruptedException interruptedException) {
					Thread.currentThread().interrupt();
				}
			}
			Integer scripted = scriptedStatuses.poll();
			int status = scripted == null ? 200 : scripted;
			byte[] response = (status == 200 ? responseBody : errorBody).getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", status == 200 ? "application/json" : errorContentType);
			exchange.sendResponseHeaders(status, response.length);
			exchange.getResponseBody().write(response);
			exchange.close();
		});
		server.start();
	}

	@AfterEach
	void stopAll() {
		clients.forEach(PrismClient::close);
		server.stop(0);
	}

	private PrismClient.Builder builder() {
		return PrismClient.builder()
			.baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
			.apiKey("secret-key")
			.backoff(Duration.ofMillis(10), Duration.ofMillis(50))
			.errorListener(errors::add);
	}

	private PrismClient start(PrismClient.Builder builder) {
		PrismClient client = builder.build();
		clients.add(client);
		return client;
	}

	/** Starts a client whose fault waits are measured on {@link #clockNow}, so a test moves past a wait without sleeping. */
	private PrismClient startWithClock(PrismClient.Builder builder) {
		PrismClient client = new PrismClient(builder, clock);
		clients.add(client);
		return client;
	}

	private int sentEventCount() {
		return requests.stream().mapToInt((request) -> request.body().get("events").size()).sum();
	}

	private void awaitRequests(int count) throws InterruptedException {
		awaitTrue(() -> requests.size() >= count);
	}

	@Test
	void sendsBearerKeyAndSnakeCaseBody() throws Exception {
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("page_view", 2.5, Map.of("plan", "pro", "count", 3, "beta", true)).withActor(new Actor("player", "actor-1")));
		client.flush();

		assertEquals(1, requests.size());
		ReceivedRequest request = requests.get(0);
		assertEquals("Bearer secret-key", request.authorization());
		assertEquals("/v1/ingest POST", request.path());
		JsonNode event = request.body().get("events").get(0);
		assertEquals("page_view", event.get("event_name").asText());
		assertEquals("player", event.get("actor_kind").asText());
		assertEquals("actor-1", event.get("actor_id").asText());
		assertEquals(2.5, event.get("value").asDouble());
		assertEquals("pro", event.get("properties").get("plan").asText());
		assertTrue(errors.isEmpty());
	}

	@Test
	void sendsAFullBatchAtOnceAndTheRemainderOnTheInterval() throws Exception {
		PrismClient client = start(builder().flushInterval(Duration.ofMillis(100)).maxBatchSize(3));
		for (int i = 0; i < 7; i++) {
			client.queuePoint(new Point("event" + i));
		}
		awaitRequests(3);

		assertEquals(List.of(3, 3, 1), requests.stream().map((request) -> request.body().get("events").size()).toList());
	}

	@Test
	void retriesTemporaryFailureWithSameBatchId() {
		scriptedStatuses.add(503);
		scriptedStatuses.add(429);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("retry_me"));
		client.flush();

		assertEquals(3, requests.size());
		String batchId = requests.get(0).body().get("batch_id").asText();
		assertTrue(requests.stream().allMatch((request) -> request.body().get("batch_id").asText().equals(batchId)));
		assertTrue(errors.isEmpty());
	}

	private void queueLargeBatch(PrismClient client, int points) {
		for (int i = 0; i < points; i++) {
			client.queuePoint(new Point("page_view", i, Map.of("path", "/docs/page-" + i, "plan", "pro")));
		}
	}

	@ParameterizedTest
	@CsvSource({"1,", "40,gzip"})
	void compressesOnlyBodiesLargeEnoughToBenefit(int points, String expectedEncoding) {
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		queueLargeBatch(client, points);
		client.flush();

		assertEquals(1, requests.size());
		ReceivedRequest request = requests.get(0);
		assertEquals(expectedEncoding, request.contentEncoding());
		assertEquals(points, request.body().get("events").size());
		assertEquals("/docs/page-" + (points - 1), request.body().get("events").get(points - 1).get("properties").get("path").asText());
		if (expectedEncoding != null) {
			assertTrue(request.wireBytes() < request.body().toString().length() / 2);
		}
	}

	@Test
	void gzippedRetryKeepsBatchAndEventsAndRefreshesSentAt() {
		scriptedStatuses.add(503);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		queueLargeBatch(client, 40);
		client.flush();

		assertEquals(2, requests.size());
		ReceivedRequest first = requests.get(0);
		ReceivedRequest retry = requests.get(1);
		assertEquals("gzip", retry.contentEncoding());
		assertEquals(first.body().get("batch_id"), retry.body().get("batch_id"));
		assertEquals(first.body().get("events"), retry.body().get("events"));
		assertTrue(OffsetDateTime.parse(retry.body().get("sent_at").asText()).isAfter(OffsetDateTime.parse(first.body().get("sent_at").asText())));
	}

	@Test
	void keepsABatchWhenRetriesRunOutInsteadOfReportingItLost() {
		for (int i = 0; i < 3; i++) {
			scriptedStatuses.add(503);
		}
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)).maxRetries(2));
		client.queuePoint(new Point("kept"));
		client.flush();

		assertEquals(3, requests.size());
		assertTrue(errors.isEmpty());
		assertEquals(0, client.stats().failedBatches());
		assertEquals(1, client.stats().queueDepth());
	}

	@Test
	void regressionKeptBatchIsResentFirstWithSameBatchIdAndNothingIsLost() throws Exception {
		for (int i = 0; i < 3; i++) {
			scriptedStatuses.add(503);
		}
		PrismClient client = startWithClock(builder().flushInterval(Duration.ofHours(1)).maxRetries(2));
		client.queuePoint(new Point("kept"));
		client.flush();
		clockNow.set(clockNow.get().plus(Duration.ofMinutes(1)));
		client.wakeWorker();
		awaitRequests(4);
		client.close();

		assertEquals(1, requests.stream().map((request) -> request.body().get("batch_id").asText()).distinct().count());
		assertEquals(List.of(1, 1, 1, 1), requests.stream().map((request) -> request.body().get("events").size()).toList());
		assertEquals(1, client.stats().sent());
		assertEquals(0, client.stats().dropped());
		assertEquals(0, client.stats().failedBatches());
		assertTrue(errors.isEmpty());
	}

	@Test
	void regressionFullQueueProbesAKeptBatchEveryTwoSecondsNotOnEveryNewDeadline() throws Exception {
		for (int i = 0; i < 3; i++) {
			scriptedStatuses.add(503);
		}
		Instant start = clockNow.get();
		PrismClient client = startWithClock(builder().maxRetries(0).maxQueueSize(2));
		client.queuePoint(new Point("first"));
		client.queuePoint(new Point("second"));
		client.flush();
		client.queuePoint(new Point("third"));
		client.queuePoint(new Point("fourth"));
		awaitRequests(2);
		clockNow.set(start.plus(Duration.ofSeconds(1)));
		client.wakeWorker();
		clockNow.set(start.plus(Duration.ofSeconds(2)));
		client.wakeWorker();
		awaitRequests(3);

		assertEquals(List.of(start, start, start.plus(Duration.ofSeconds(2))),
			requests.stream().map(ReceivedRequest::clockAt).toList());
		assertTrue(errors.isEmpty());
	}

	@Test
	void regressionCloseWithAKeptBatchMakesOneLastTry() {
		for (int i = 0; i < 4; i++) {
			scriptedStatuses.add(503);
		}
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)).maxRetries(2));
		client.queuePoint(new Point("kept"));
		client.flush();
		client.close();

		assertEquals(4, requests.size());
		assertEquals(1, errors.size());
		assertEquals(PrismError.Reason.RETRIES_EXHAUSTED, errors.get(0).reason());
		assertEquals(1, errors.get(0).pointCount());
	}

	@Test
	void regressionFlushReturnsWhileTheBatchIsKeptWithoutReportingIt() {
		for (int i = 0; i < 3; i++) {
			scriptedStatuses.add(503);
		}
		PrismClient client = startWithClock(builder().flushInterval(Duration.ofHours(1)).maxRetries(2));
		client.queuePoint(new Point("kept"));
		client.flush();

		assertTrue(errors.isEmpty());
		assertEquals(1, client.stats().queueDepth());
		assertNotNull(client.health().nextAttemptAt());
	}

	@Test
	void regressionGivenUpBatchWaitsTheFirstTransientWaitNotTheRetryDoublings() {
		for (int i = 0; i < 6; i++) {
			scriptedStatuses.add(503);
		}
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("doomed"));
		client.flush();

		assertEquals(6, requests.size());
		Duration wait = Duration.between(Instant.now(), client.health().nextAttemptAt());
		assertTrue(wait.compareTo(Duration.ofSeconds(29)) > 0 && wait.compareTo(Duration.ofSeconds(30)) <= 0, wait.toString());
	}

	static Stream<Arguments> rejectedBatchResponses() {
		return Stream.of(
			Arguments.of(400, "application/json", "{\"code\":\"invalid_batch\",\"detail\":\"events[0].event_name is blank\"}",
				List.of("400", "invalid_batch", "events[0].event_name is blank"), List.of("endpoint URL")),
			Arguments.of(406, "text/html", "<html>Not Acceptable " + "x".repeat(400) + "</html>",
				List.of("406", "text/html", "<html>Not Acceptable", "check the configured endpoint URL"), List.of()));
	}

	@ParameterizedTest
	@MethodSource("rejectedBatchResponses")
	void describesARejectedBatchFromItsProblemOrRawBody(int status, String contentType, String body,
														List<String> expectedFragments, List<String> unexpectedFragments) {
		errorContentType = contentType;
		errorBody = body;
		scriptedStatuses.add(status);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("bad"));
		client.flush();

		assertEquals(1, errors.size());
		assertEquals(PrismError.Reason.BATCH_REJECTED, errors.get(0).reason());
		String message = errors.get(0).message();
		expectedFragments.forEach((fragment) -> assertTrue(message.contains(fragment), fragment));
		unexpectedFragments.forEach((fragment) -> assertFalse(message.contains(fragment), fragment));
		assertTrue(message.contains("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/ingest"));
		assertTrue(message.length() < 500);
	}

	@Test
	void sendsNothingWhileAConnectionFaultIsWaitedOut() throws Exception {
		scriptedStatuses.add(401);
		PrismClient client = start(builder().flushInterval(Duration.ofMillis(10)));
		client.queuePoint(new Point("first"));
		awaitRequests(1);
		client.queuePoint(new Point("second"));
		Thread.sleep(300);

		assertEquals(1, requests.size());
		assertEquals(1, errors.size());
		assertEquals(PrismError.Reason.BATCH_REJECTED, errors.get(0).reason());
		assertEquals(401, errors.get(0).statusCode());
	}

	@Test
	void dropsNewPointsWhenQueueIsFull() {
		responseDelayMillis = 300;
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)).maxBatchSize(1).maxQueueSize(2));
		for (int i = 0; i < 20; i++) {
			client.queuePoint(new Point("event" + i));
		}

		assertTrue(errors.size() >= 1);
		assertTrue(errors.stream().allMatch((error) -> error.reason() == PrismError.Reason.QUEUE_FULL));
		client.flush();
		assertEquals(20 - errors.size(), sentEventCount());
	}

	@Test
	void closeSendsEverythingQueued() {
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		for (int i = 0; i < 7; i++) {
			client.queuePoint(new Point("event" + i));
		}
		client.close();

		assertEquals(7, sentEventCount());
		assertFalse(client.queuePoint(new Point("late")));
		assertEquals(PrismError.Reason.CLOSED, errors.get(errors.size() - 1).reason());
		assertEquals(7, client.stats().sent());
		assertEquals(1, client.stats().dropped());
	}

	@Test
	void closeGivesUpAfterTimeoutAndReportsLostPoints() {
		for (int i = 0; i < 100; i++) {
			scriptedStatuses.add(503);
		}
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1))
			.backoff(Duration.ofSeconds(30), Duration.ofSeconds(30))
			.closeTimeout(Duration.ofMillis(200)));
		client.queuePoint(new Point("stuck"));
		client.close();

		assertEquals(1, errors.stream().mapToInt(PrismError::pointCount).sum());
	}

	@Test
	void closeWakesARetryWaitAndMakesOneLastTryThatIsNotRetried() throws Exception {
		scriptedStatuses.add(503);
		scriptedStatuses.add(503);
		PrismClient client = start(builder().flushInterval(Duration.ofMillis(10))
			.maxRetries(3)
			.backoff(Duration.ofSeconds(30), Duration.ofSeconds(30)));
		client.queuePoint(new Point("waiting"));
		awaitTrue(() -> client.stats().retries() == 1);
		client.close();

		assertEquals(2, requests.size());
		assertEquals(1, client.stats().failedBatches());
		assertEquals(0, client.stats().sent());
	}

	@Test
	void closeOnAKnownFaultDropsTheRestAfterTheLastTryFails() {
		for (int i = 0; i < 3; i++) {
			scriptedStatuses.add(503);
		}
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)).maxRetries(1).maxBatchSize(2));
		client.queuePoint(new Point("first"));
		client.flush();
		for (int i = 0; i < 5; i++) {
			client.queuePoint(new Point("queued" + i));
		}
		client.close();

		assertEquals(3, requests.size());
		assertEquals(1, client.stats().failedBatches());
		assertEquals(1, client.deliveryStats().failed().total());
		assertEquals(5, client.deliveryStats().dropped().total());
		assertEquals(0, client.stats().sent());
	}

	@Test
	void closeOnAKnownFaultDeliversEverythingWhenTheLastTryRecovers() {
		scriptedStatuses.add(503);
		scriptedStatuses.add(503);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)).maxRetries(1).maxBatchSize(2));
		client.queuePoint(new Point("first"));
		client.flush();
		for (int i = 0; i < 5; i++) {
			client.queuePoint(new Point("queued" + i));
		}
		client.close();

		assertEquals(6, client.stats().sent());
		assertEquals(0, client.deliveryStats().failed().total());
		assertEquals(0, client.deliveryStats().dropped().total());
		assertEquals(6, requests.size());
	}

	@Test
	void closeOnAKnownFaultStillSendsTheRestWhenTheLastTryIsOnlyRejected() {
		scriptedStatuses.add(503);
		scriptedStatuses.add(503);
		scriptedStatuses.add(400);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)).maxRetries(1).maxBatchSize(2));
		client.queuePoint(new Point("first"));
		client.flush();
		for (int i = 0; i < 5; i++) {
			client.queuePoint(new Point("queued" + i));
		}
		client.close();

		assertEquals(5, client.stats().sent());
		assertEquals(1, client.deliveryStats().failed().total());
		assertEquals(0, client.deliveryStats().dropped().total());
	}

	@Test
	void closeRetriesAFirstFailureThatHappensDuringTheClose() {
		scriptedStatuses.add(503);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("late_failure"));
		client.close();

		assertEquals(2, requests.size());
		assertEquals(1, client.stats().sent());
		assertTrue(errors.isEmpty());
	}

	@Test
	void isThreadSafeUnderConcurrentQueuePoint() throws Exception {
		PrismClient client = start(builder().flushInterval(Duration.ofMillis(50)).maxBatchSize(50).maxQueueSize(100_000));
		int threads = 8;
		int pointsPerThread = 500;
		CountDownLatch ready = new CountDownLatch(threads);
		CountDownLatch go = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		AtomicInteger queued = new AtomicInteger();
		for (int t = 0; t < threads; t++) {
			executor.submit(() -> {
				ready.countDown();
				go.await();
				for (int i = 0; i < pointsPerThread; i++) {
					client.queuePoint(new Point("concurrent", i));
					queued.incrementAndGet();
				}
				return null;
			});
		}
		ready.await();
		go.countDown();
		executor.shutdown();
		assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
		client.flush();

		assertEquals(threads * pointsPerThread, queued.get());
		assertEquals(threads * pointsPerThread, sentEventCount());
		assertTrue(requests.stream().allMatch((request) -> request.body().get("events").size() <= 50));
		assertTrue(errors.isEmpty());
	}

	@Test
	void rejectsInvalidPointsAtTheCallSite() {
		assertThrows(IllegalArgumentException.class, () -> new Point(" "));
		assertThrows(IllegalArgumentException.class, () -> new Point("ok", 1.0, Map.of("1bad", "v")));
		Map<String, Object> tooMany = new java.util.HashMap<>();
		for (int i = 0; i < 65; i++) {
			tooMany.put("key" + i, i);
		}
		assertThrows(IllegalArgumentException.class, () -> new Point("ok", 1.0, tooMany));
	}

	@Test
	void mergesDefaultPropertiesAndPointKeysWin() {
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1))
			.defaultProperties(Map.of("server", "eu-1", "plan", "free")));
		assertTrue(client.queuePoint(new Point("with_props", 1.0, Map.of("plan", "pro"))));
		assertTrue(client.queuePoint(new Point("no_props")));
		client.flush();

		JsonNode first = requests.get(0).body().get("events").get(0).get("properties");
		assertEquals("pro", first.get("plan").asText());
		assertEquals("eu-1", first.get("server").asText());
		JsonNode second = requests.get(0).body().get("events").get(1).get("properties");
		assertEquals("free", second.get("plan").asText());
		assertEquals("eu-1", second.get("server").asText());
	}

	@Test
	void dropsPointWhoseMergedPropertiesExceedTheLimit() {
		Map<String, Object> defaults = new java.util.HashMap<>();
		for (int i = 0; i < 10; i++) {
			defaults.put("default" + i, i);
		}
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)).defaultProperties(defaults));
		Map<String, Object> pointProperties = new java.util.HashMap<>();
		for (int i = 0; i < 60; i++) {
			pointProperties.put("key" + i, i);
		}
		assertFalse(client.queuePoint(new Point("too_big", 1.0, pointProperties)));
		assertTrue(client.queuePoint(new Point("fine")));
		client.flush();

		assertEquals(1, errors.size());
		assertEquals(PrismError.Reason.INVALID_POINT, errors.get(0).reason());
		assertEquals(1, sentEventCount());
	}

	@Test
	void statsCountQueuedSentDroppedRetriesAndFailures() {
		scriptedStatuses.add(503);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("one"));
		client.queuePoint(new Point("two"));
		client.flush();

		PrismStats afterSuccess = client.stats();
		assertEquals(2, afterSuccess.queued());
		assertEquals(2, afterSuccess.sent());
		assertEquals(2, afterSuccess.retries());
		assertEquals(0, afterSuccess.dropped());
		assertEquals(0, afterSuccess.queueDepth());

		scriptedStatuses.add(401);
		client.queuePoint(new Point("three"));
		client.flush();

		PrismStats afterFailure = client.stats();
		assertEquals(3, afterFailure.queued());
		assertEquals(2, afterFailure.sent());
		assertEquals(1, afterFailure.failedBatches());
		assertEquals(1, afterFailure.dropped());
	}

	@Test
	void sendsTraitSnapshotsWithDistinctRevisions() {
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		Actor actor = new Actor("player", "actor-7");
		assertTrue(client.traits(actor, Map.of("rank", "gold")));
		assertTrue(client.traits(actor, Map.of("rank", "silver")));
		client.flush();

		JsonNode first = requests.get(0).body().get("events").get(0);
		JsonNode second = requests.get(0).body().get("events").get(1);
		assertEquals("prism.actor_traits", first.get("event_name").asText());
		assertEquals("player", first.get("actor_kind").asText());
		assertEquals("actor-7", first.get("actor_id").asText());
		assertEquals("gold", first.get("properties").get("rank").asText());
		assertFalse(first.get("properties").get("trait_revision").asText()
			.equals(second.get("properties").get("trait_revision").asText()));
	}

	@Test
	void rejectedRegistrationReportsFailureAndUnauthorizedHealth() throws Exception {
		scriptedStatuses.add(401);
		errorBody = "{\"code\":\"invalid_key\"}";
		PrismClient client = start(builder());
		ServerRegistration registration = new ServerRegistration(ServerIdentity.generate(), "lobby-1", "paper", "1.2.3", "1.21", null);

		ServerRegistrationResult result = client.registerServer(registration).get(5, TimeUnit.SECONDS);

		assertInstanceOf(ServerRegistrationResult.Failed.class, result);
		assertEquals("invalid_key", ((ServerRegistrationResult.Failed) result).problemCode());
		assertEquals(ConnectionState.UNAUTHORIZED, client.health().state());
		assertEquals(0, client.stats().dropped());
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void serverDeletedReplyEndsDeliveryWithoutRetry(boolean deletedInAcceptedReply) {
		if (deletedInAcceptedReply) {
			responseBody = "{\"accepted\":0,\"rejected\":[{\"index\":0,\"code\":\"server_deleted\",\"message\":\"gone\"}]}";
		} else {
			scriptedStatuses.add(410);
			errorBody = "{\"code\":\"server_deleted\"}";
		}
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("first"));
		client.flush();

		assertEquals(ConnectionState.SERVER_DELETED, client.health().state());
		assertEquals(1, requests.size());
		assertFalse(client.queuePoint(new Point("later")));
		client.flush();
		assertEquals(1, requests.size());
		assertEquals(2, client.stats().dropped(), "the refused batch and the later point are both lost");
	}

	@Test
	void requestsNeverExceedTheItemAndByteLimits() throws Exception {
		String largeValue = "x".repeat(1024);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		for (int i = 0; i < 1100; i++) {
			client.queuePoint(new Point("bulk", 1, Map.of("payload", largeValue)));
		}
		client.flush();

		assertEquals(1100, sentEventCount());
		assertTrue(requests.size() >= 3, "1100 points need at least three requests, got " + requests.size());
		for (ReceivedRequest request : requests) {
			assertTrue(request.body().get("events").size() <= 500);
			assertTrue(objectMapper.writeValueAsBytes(request.body()).length <= 1_048_576);
		}
		assertTrue(errors.isEmpty());
	}

	@Test
	void indexedRejectionsAreNotReplayed() {
		responseBody = "{\"accepted\":1,\"rejected\":[{\"index\":1,\"code\":\"invalid_value\",\"message\":\"bad\"}]}";
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("good"));
		client.queuePoint(new Point("bad_one"));
		client.flush();

		assertEquals(1, requests.size());
		assertEquals(0, client.deliveryStats().retries().events());
		assertEquals(1, errors.size());
		assertEquals(PrismError.Reason.POINT_REJECTED, errors.get(0).reason());
	}

	@Test
	void apiKeyNeverAppearsInErrorMessages() {
		scriptedStatuses.add(400);
		errorBody = "{\"code\":\"invalid_batch\",\"detail\":\"key secret-key is not allowed\"}";
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("keyed"));
		client.flush();

		assertEquals(1, errors.size());
		assertFalse(errors.get(0).message().contains("secret-key"));
		assertFalse(client.deliveryStats().lastError().message().contains("secret-key"));
		assertFalse(client.health().toString().contains("secret-key"));
	}

	@Test
	void clientIpIsSentOnlyInTheEventBody() {
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queueWithClientIp(new Point("network.join", 0, Map.of("player_name", "Steve")), new ClientIp("203.0.113.7"));
		client.flush();

		JsonNode event = requests.get(0).body().get("events").get(0);
		assertEquals("203.0.113.7", event.get("client_ip").asText());
		assertFalse(event.get("properties").has("client_ip"));
		assertFalse(event.get("properties").toString().contains("203.0.113.7"));
	}

	@Test
	void clientIpStaysOutOfDiagnosticsAndErrors() {
		String address = "203.0.113.99";
		ClientIp clientIp = new ClientIp(address);
		assertFalse(clientIp.toString().contains(address));
		assertNotEquals(clientIp, new ClientIp(address));

		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)).maxQueueSize(1));
		assertTrue(client.queueWithClientIp(new Point("join"), clientIp));
		assertFalse(client.queueWithClientIp(new Point("join_again"), new ClientIp("198.51.100.4")));
		assertFalse(client.queueWithClientIp(new Point("join_null"), null));
		errors.forEach((error) -> assertFalse(error.message().contains("198.51.100.4")));
		assertFalse(client.stats().toString().contains("198.51.100.4"));
		assertFalse(client.deliveryStats().toString().contains("198.51.100.4"));
		assertFalse(client.health().toString().contains("198.51.100.4"));
		assertFalse(client.deliveryStats().toString().contains(address));
		assertFalse(client.health().toString().contains(address));
	}

	@ParameterizedTest
	@MethodSource("invalidBuilderSettings")
	void regressionRejectsInvalidBuilderSettings(String settingName, UnaryOperator<PrismClient.Builder> applySetting) {
		PrismClient.Builder builder = PrismClient.builder().baseUrl("http://127.0.0.1:1").apiKey("secret-key");

		IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () -> applySetting.apply(builder));
		assertTrue(exception.getMessage().contains(settingName), exception.getMessage());
	}

	static Stream<Arguments> invalidBuilderSettings() {
		return Stream.of(
			Arguments.of("flushInterval", (UnaryOperator<PrismClient.Builder>) (builder) -> builder.flushInterval(Duration.ZERO)),
			Arguments.of("requestTimeout", (UnaryOperator<PrismClient.Builder>) (builder) -> builder.requestTimeout(Duration.ofSeconds(-1))),
			Arguments.of("closeTimeout", (UnaryOperator<PrismClient.Builder>) (builder) -> builder.closeTimeout(Duration.ZERO)),
			Arguments.of("initialBackoff", (UnaryOperator<PrismClient.Builder>) (builder) ->
				builder.backoff(Duration.ofMillis(-1), Duration.ofSeconds(1))),
			Arguments.of("maxBackoff", (UnaryOperator<PrismClient.Builder>) (builder) ->
				builder.backoff(Duration.ofSeconds(2), Duration.ofSeconds(1))),
			Arguments.of("apiKey", (UnaryOperator<PrismClient.Builder>) (builder) -> builder.apiKey("")),
			Arguments.of("apiKey", (UnaryOperator<PrismClient.Builder>) (builder) -> builder.apiKey("   ")),
			Arguments.of("baseUrl", (UnaryOperator<PrismClient.Builder>) (builder) -> builder.baseUrl("ftp://prism.example.com")),
			Arguments.of("baseUrl", (UnaryOperator<PrismClient.Builder>) (builder) -> builder.baseUrl("prism.example.com/api")),
			Arguments.of("baseUrl", (UnaryOperator<PrismClient.Builder>) (builder) -> builder.baseUrl("not a url")));
	}
}
