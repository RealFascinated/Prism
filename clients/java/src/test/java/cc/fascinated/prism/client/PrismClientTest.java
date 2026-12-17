package cc.fascinated.prism.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import cc.fascinated.prism.client.delivery.ConnectionState;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrismClientTest {

	private record ReceivedRequest(String authorization, String path, JsonNode body) {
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
	private HttpServer server;

	@BeforeEach
	void startServer() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", (exchange) -> {
			String rawBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			requests.add(new ReceivedRequest(
				exchange.getRequestHeaders().getFirst("Authorization"),
				exchange.getRequestURI().getPath() + " " + exchange.getRequestMethod(),
				objectMapper.readTree(rawBody)));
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

	private int sentEventCount() {
		return requests.stream().mapToInt((request) -> request.body().get("events").size()).sum();
	}

	private void awaitRequests(int count) throws InterruptedException {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (requests.size() < count && System.nanoTime() < deadline) {
			Thread.sleep(10);
		}
		assertTrue(requests.size() >= count, "expected " + count + " requests, got " + requests.size());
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
		assertTrue(request.body().hasNonNull("batch_id"));
		assertTrue(request.body().hasNonNull("sent_at"));
		JsonNode event = request.body().get("events").get(0);
		assertEquals("page_view", event.get("event_name").asText());
		assertEquals("player", event.get("actor_kind").asText());
		assertEquals("actor-1", event.get("actor_id").asText());
		assertEquals(2.5, event.get("value").asDouble());
		assertTrue(event.hasNonNull("timestamp"));
		assertEquals("pro", event.get("properties").get("plan").asText());
		assertEquals(3, event.get("properties").get("count").asInt());
		assertTrue(event.get("properties").get("beta").asBoolean());
		assertTrue(errors.isEmpty());
	}

	@Test
	void sendsFullBatchesWithoutWaitingForTheInterval() throws Exception {
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)).maxBatchSize(3));
		for (int i = 0; i < 6; i++) {
			client.queuePoint(new Point("event" + i));
		}
		awaitRequests(2);

		assertEquals(2, requests.size());
		assertEquals(3, requests.get(0).body().get("events").size());
		assertEquals(3, requests.get(1).body().get("events").size());
	}

	@Test
	void sendsPartialBatchOnInterval() throws Exception {
		PrismClient client = start(builder().flushInterval(Duration.ofMillis(100)));
		client.queuePoint(new Point("tick"));
		awaitRequests(1);

		assertEquals(1, sentEventCount());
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

	@Test
	void reportsWhenRetriesRunOut() {
		for (int i = 0; i < 10; i++) {
			scriptedStatuses.add(503);
		}
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)).maxRetries(2));
		client.queuePoint(new Point("doomed"));
		client.flush();

		assertEquals(3, requests.size());
		assertEquals(1, errors.size());
		assertEquals(PrismError.Reason.RETRIES_EXHAUSTED, errors.get(0).reason());
		assertEquals(1, errors.get(0).pointCount());
	}

	@Test
	void doesNotRetryAuthenticationFailure() {
		scriptedStatuses.add(401);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("unauthorized"));
		client.flush();

		assertEquals(1, requests.size());
		assertEquals(1, errors.size());
		assertEquals(PrismError.Reason.BATCH_REJECTED, errors.get(0).reason());
		assertEquals(401, errors.get(0).statusCode());
	}

	@Test
	void includesProblemCodeAndDetailWhenBatchRejected() {
		errorBody = "{\"code\":\"invalid_batch\",\"detail\":\"events[0].event_name is blank\"}";
		scriptedStatuses.add(400);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("bad"));
		client.flush();

		assertEquals(1, errors.size());
		assertEquals(PrismError.Reason.BATCH_REJECTED, errors.get(0).reason());
		assertTrue(errors.get(0).message().contains("400"));
		assertTrue(errors.get(0).message().contains("invalid_batch"));
		assertTrue(errors.get(0).message().contains("events[0].event_name is blank"));
		assertTrue(errors.get(0).message().contains("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/ingest"));
		assertFalse(errors.get(0).message().contains("endpoint URL"));
	}

	@Test
	void describesNonProblemRejectionWithContentTypeAndBodyExcerpt() {
		errorContentType = "text/html";
		errorBody = "<html>Not Acceptable " + "x".repeat(400) + "</html>";
		scriptedStatuses.add(406);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("bad"));
		client.flush();

		assertEquals(1, errors.size());
		String message = errors.get(0).message();
		assertTrue(message.contains("406"));
		assertTrue(message.contains("text/html"));
		assertTrue(message.contains("<html>Not Acceptable"));
		assertTrue(message.contains("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/ingest"));
		assertTrue(message.contains("check the configured endpoint URL"));
		assertTrue(message.length() < 500);
	}

	@Test
	void describesEmptyRejectionBody() {
		errorBody = "";
		scriptedStatuses.add(406);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("bad"));
		client.flush();

		assertEquals(1, errors.size());
		assertTrue(errors.get(0).message().contains("406"));
		assertTrue(errors.get(0).message().contains("empty body"));
	}

	@Test
	void reportsPerPointRejections() {
		responseBody = "{\"accepted\":1,\"rejected\":[{\"index\":1,\"code\":\"invalid_value\",\"message\":\"bad\"}]}";
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("good"));
		client.queuePoint(new Point("bad_one"));
		client.flush();

		assertEquals(1, errors.size());
		assertEquals(PrismError.Reason.POINT_REJECTED, errors.get(0).reason());
		assertTrue(errors.get(0).message().contains("bad_one"));
		assertTrue(errors.get(0).message().contains("invalid_value"));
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
		assertThrows(IllegalArgumentException.class, () -> new Point("x".repeat(129)));
		assertThrows(IllegalArgumentException.class, () -> new Point("ok", 1.0, Map.of("1bad", "v")));
		assertThrows(IllegalArgumentException.class, () -> new Point("ok", 1.0, Map.of("nested", Map.of())));
		assertThrows(IllegalArgumentException.class, () -> new Point("ok", Double.NaN));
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
	void validatesDefaultPropertiesAtBuild() {
		assertThrows(IllegalArgumentException.class, () -> PrismClient.builder().defaultProperties(Map.of("1bad", "v")));
		Map<String, Object> tooMany = new java.util.HashMap<>();
		for (int i = 0; i < 65; i++) {
			tooMany.put("key" + i, i);
		}
		assertThrows(IllegalArgumentException.class, () -> PrismClient.builder().defaultProperties(tooMany));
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
	void queuePointReturnsFalseWithoutThrowingWhenQueueIsFullOrNull() {
		responseDelayMillis = 300;
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)).maxBatchSize(1).maxQueueSize(1));
		int accepted = 0;
		for (int i = 0; i < 20; i++) {
			if (client.queuePoint(new Point("event" + i))) {
				accepted++;
			}
		}
		assertTrue(accepted < 20);
		assertEquals(20 - accepted, errors.size());
		assertFalse(client.queuePoint(null));
		assertEquals(PrismError.Reason.INVALID_POINT, errors.get(errors.size() - 1).reason());
	}

	@Test
	void lenientPointTruncatesAndDropsInvalidProperties() {
		Map<String, Object> properties = new java.util.LinkedHashMap<>();
		properties.put("long_text", "x".repeat(2000));
		properties.put("1bad", "v");
		properties.put("nested", Map.of());
		properties.put("nan", Double.NaN);
		properties.put("null_value", null);
		properties.put("ok", 3);
		properties.put(null, "v");
		properties.put("k".repeat(129), "v");
		Point point = Point.lenient("lenient", Double.POSITIVE_INFINITY, properties);

		assertNull(point.value());
		assertEquals(Set.of("long_text", "ok"), point.properties().keySet());
		assertEquals(1024, ((String) point.properties().get("long_text")).length());

		Map<String, Object> many = new java.util.LinkedHashMap<>();
		for (int i = 0; i < 100; i++) {
			many.put("key" + i, i);
		}
		assertEquals(64, Point.lenient("many", 1.0, many).properties().size());
		assertEquals(Map.of(), Point.lenient("none", null, null).properties());
		assertThrows(IllegalArgumentException.class, () -> Point.lenient(" ", 1.0, Map.of()));
		assertThrows(IllegalArgumentException.class, () -> Point.lenient("x".repeat(129), 1.0, Map.of()));
	}

	@Test
	void statsCountQueuedSentDroppedRetriesAndFailures() {
		scriptedStatuses.add(503);
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		assertNull(client.stats().lastErrorAt());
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
		assertNotNull(afterFailure.lastErrorAt());
	}

	@Test
	void omitsActorFieldsWhenPointHasNoActor() {
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("anonymous"));
		client.flush();

		JsonNode event = requests.get(0).body().get("events").get(0);
		assertFalse(event.hasNonNull("actor_kind"));
		assertFalse(event.hasNonNull("actor_id"));
	}

	@Test
	void validatesActorKindAndIdLength() {
		assertThrows(IllegalArgumentException.class, () -> new Actor("Player", "a"));
		assertThrows(IllegalArgumentException.class, () -> new Actor("1player", "a"));
		assertThrows(IllegalArgumentException.class, () -> new Actor("player", " "));
		assertThrows(IllegalArgumentException.class, () -> new Actor("player", "x".repeat(1025)));
		assertEquals("x".repeat(1024), new Actor("player", "x".repeat(1024)).id());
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
	void refusesTraitsThatUseTheReservedRevisionKey() {
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		assertFalse(client.traits(new Actor("player", "actor-7"), Map.of("trait_revision", "mine")));
		assertEquals(PrismError.Reason.INVALID_POINT, errors.get(0).reason());
	}

	@Test
	void sendsServerRegistrationAsBearerPut() throws Exception {
		PrismClient client = start(builder());
		ServerIdentity identity = ServerIdentity.generate();
		ServerRegistration registration = new ServerRegistration(identity, "lobby-1", "paper", "1.2.3", null);
		client.registerServer(registration).get(5, TimeUnit.SECONDS);

		ReceivedRequest request = requests.get(0);
		assertEquals("Bearer secret-key", request.authorization());
		assertEquals("/v1/servers/" + identity.id() + "/registration PUT", request.path());
		assertEquals("lobby-1", request.body().get("name").asText());
		assertEquals("paper", request.body().get("software").asText());
		assertEquals("1.2.3", request.body().get("plugin_version").asText());
		assertFalse(request.body().hasNonNull("game_version"));
		assertTrue(errors.isEmpty());
		assertEquals(0, client.stats().sent());
	}

	@Test
	void rejectedRegistrationReportsFailureAndUnauthorizedHealth() throws Exception {
		scriptedStatuses.add(401);
		errorBody = "{\"code\":\"invalid_key\"}";
		PrismClient client = start(builder());
		ServerRegistration registration = new ServerRegistration(ServerIdentity.generate(), "lobby-1", "paper", "1.2.3", "1.21");

		ServerRegistrationResult result = client.registerServer(registration).get(5, TimeUnit.SECONDS);

		assertInstanceOf(ServerRegistrationResult.Failed.class, result);
		assertEquals(ConnectionState.UNAUTHORIZED, client.health().state());
		assertEquals(0, client.stats().dropped());
	}

	@Test
	void closeAsyncReturnsTheSameFutureEveryTime() throws Exception {
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)));
		client.queuePoint(new Point("last"));
		CompletableFuture<Void> first = client.closeAsync();
		assertSame(first, client.closeAsync());
		first.get(5, TimeUnit.SECONDS);
		assertEquals(1, sentEventCount());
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
	void overflowedMetricsAreCountedAsServerOverflow() {
		responseBody = "{\"accepted\":0,\"accepted_metrics\":1,\"overflowed_metrics\":3}";
		PrismClient client = start(builder().flushInterval(Duration.ofHours(1)).metricsFlushInterval(Duration.ofHours(1)));
		client.counter("hits", null).add(1);
		client.flush();

		assertEquals(3, client.deliveryStats().serverOverflow());
		assertTrue(errors.isEmpty());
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
	void sendsNothingWhileAConnectionFaultIsWaitedOut() throws Exception {
		scriptedStatuses.add(401);
		PrismClient client = start(builder().flushInterval(Duration.ofMillis(10)));
		client.queuePoint(new Point("first"));
		awaitRequests(1);
		client.queuePoint(new Point("second"));
		Thread.sleep(300);

		assertEquals(1, requests.size());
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

		IllegalArgumentException tooLong = assertThrows(IllegalArgumentException.class, () -> new ClientIp("203.0.113." + "9".repeat(60)));
		assertFalse(tooLong.getMessage().contains("203.0.113"));
		assertThrows(IllegalArgumentException.class, () -> new ClientIp(" "));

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
}
