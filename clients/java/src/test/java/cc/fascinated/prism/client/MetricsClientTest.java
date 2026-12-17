package cc.fascinated.prism.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetricsClientTest {

	private final ObjectMapper objectMapper = new ObjectMapper();
	private final List<JsonNode> requests = new CopyOnWriteArrayList<>();
	private final List<PrismError> errors = new CopyOnWriteArrayList<>();
	private final List<PrismClient> clients = new CopyOnWriteArrayList<>();
	private HttpServer server;

	@BeforeEach
	void startServer() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", (exchange) -> {
			requests.add(objectMapper.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
			byte[] response = "{\"accepted\":1,\"rejected\":[]}".getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, response.length);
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

	private PrismClient start(PrismClient.Builder builder) {
		PrismClient client = builder
			.baseUrl("http://127.0.0.1:" + server.getAddress().getPort())
			.apiKey("secret-key")
			.errorListener(errors::add)
			.build();
		clients.add(client);
		return client;
	}

	private List<JsonNode> sentMetrics() {
		List<JsonNode> metrics = new ArrayList<>();
		requests.forEach((request) -> {
			if (request.has("metrics")) {
				request.get("metrics").forEach(metrics::add);
			}
		});
		return metrics;
	}

	@Test
	void flushSendsOnePointPerSeriesNextToTheEvents() {
		PrismClient client = start(PrismClient.builder().metricsFlushInterval(Duration.ofHours(1)));
		client.counter("hits", Map.of("route", "/")).add(2);
		client.gauge("depth").set(5);
		client.histogram("latency").record(12);
		client.queuePoint(new Point("page_view"));
		client.flush();

		assertEquals(1, requests.size());
		assertEquals(1, requests.get(0).get("events").size());
		JsonNode metrics = requests.get(0).get("metrics");
		assertEquals(3, metrics.size());
		for (JsonNode metric : metrics) {
			assertTrue(metric.get("end").asLong() > metric.get("start").asLong());
			if (metric.get("kind").asText().equals("histogram")) {
				assertEquals(1, metric.get("histogram").get("count").asLong());
				assertTrue(!metric.has("value"));
			}
		}
		assertTrue(errors.isEmpty());
	}

	@Test
	void theIntervalTurnsMetricsIntoPointsOnItsOwn() throws Exception {
		PrismClient client = start(PrismClient.builder().metricsFlushInterval(Duration.ofMillis(50)));
		client.counter("ticks").add();
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (sentMetrics().isEmpty() && System.nanoTime() < deadline) {
			Thread.sleep(10);
		}
		assertEquals(1, sentMetrics().size());
	}

	@Test
	void closeSendsPendingMetricsAndEmptyWindowsSendNothing() {
		PrismClient client = start(PrismClient.builder().metricsFlushInterval(Duration.ofHours(1)));
		client.counter("last").add(7);
		client.close();
		assertEquals(1, requests.size());
		JsonNode metric = requests.get(0).get("metrics").get(0);
		assertEquals("last", metric.get("name").asText());
		assertEquals("counter", metric.get("kind").asText());
		assertEquals(7.0, metric.get("value").asDouble());

		requests.clear();
		start(PrismClient.builder().metricsFlushInterval(Duration.ofHours(1))).close();
		assertTrue(requests.isEmpty());
	}

	@Test
	void metricPointsCountTowardsTheBatchSize() {
		PrismClient client = start(PrismClient.builder().metricsFlushInterval(Duration.ofHours(1)).maxBatchSize(2));
		for (String route : List.of("a", "b", "c")) {
			client.counter("hits", Map.of("route", route)).add();
		}
		client.close();
		assertEquals(List.of(2, 1), requests.stream().map((request) -> request.get("metrics").size()).toList());
	}

	@Test
	void warningsReachTheErrorListenerWithoutCountingAsLostPoints() {
		PrismClient client = start(PrismClient.builder().metricsFlushInterval(Duration.ofHours(1)).maxSeriesPerMetric(1));
		client.counter("bad name");
		client.counter("hits", Map.of("a", "1"));
		client.counter("hits", Map.of("a", "2"));
		assertEquals(List.of(PrismError.Reason.INVALID_METRIC, PrismError.Reason.METRIC_SERIES_OVERFLOW),
			errors.stream().map(PrismError::reason).toList());
		assertEquals(0, client.stats().dropped());
	}

	@Test
	void defaultLabelsGoOnEveryMetricPointAndCannotBeOverridden() {
		PrismClient client = start(PrismClient.builder().metricsFlushInterval(Duration.ofHours(1))
			.defaultLabels(Map.of("server", "lobby-1")));
		client.counter("hits", Map.of("route", "/", "server", "forged")).add();
		client.flush();
		JsonNode metric = sentMetrics().get(0);
		assertEquals("lobby-1", metric.get("labels").get("server").asText());
		assertEquals("/", metric.get("labels").get("route").asText());
		assertEquals(1, errors.size());
	}

	@Test
	void defaultLabelsRejectTheReservedKeyAndTooManyLabels() {
		assertThrows(IllegalArgumentException.class, () -> PrismClient.builder().defaultLabels(Map.of("__overflow__", "true")));
		Map<String, String> seventeen = new java.util.HashMap<>();
		for (int index = 0; index < 17; index++) {
			seventeen.put("label" + index, "v");
		}
		assertThrows(IllegalArgumentException.class, () -> PrismClient.builder().defaultLabels(seventeen));
	}

	@Test
	void aCollectorGaugeIsSentOnceNotOnEveryFlush() throws Exception {
		PrismClient client = start(PrismClient.builder().metricsFlushInterval(Duration.ofHours(1)));
		client.collectors().register("heap", new cc.fascinated.prism.client.collector.HeapCollector("jvm.heap_used_bytes"),
			new cc.fascinated.prism.client.collector.CollectorOptions(true, Duration.ofHours(1), Duration.ofSeconds(5), 10));
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (client.collectors().statuses().get(0).lastSuccessAt() == null && System.nanoTime() < deadline) {
			Thread.sleep(10);
		}
		client.flush();
		client.flush();
		List<JsonNode> heap = sentMetrics().stream().filter((metric) -> metric.get("name").asText().equals("jvm.heap_used_bytes")).toList();
		assertEquals(1, heap.size());
		assertEquals("gauge", heap.get(0).get("kind").asText());
		assertTrue(heap.get(0).get("end").asLong() > heap.get(0).get("start").asLong());
	}
}
