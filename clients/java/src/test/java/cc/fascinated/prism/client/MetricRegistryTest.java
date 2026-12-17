package cc.fascinated.prism.client;

import cc.fascinated.prism.client.generated.model.IngestHistogram;
import cc.fascinated.prism.client.generated.model.IngestMetric;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetricRegistryTest {

	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL);

	private static final Comparator<JsonNode> NUMERIC_EQUALITY = (first, second) -> {
		if (first.isNumber() && second.isNumber()) {
			return Double.compare(first.asDouble(), second.asDouble());
		}
		return first.equals(second) ? 0 : 1;
	};

	private record Warning(PrismError.Reason reason, String message) {
	}

	private final List<Warning> warnings = new CopyOnWriteArrayList<>();

	private MetricRegistry newRegistry(int maxSeriesPerMetric) {
		return newRegistry(maxSeriesPerMetric, Map.of());
	}

	private MetricRegistry newRegistry(int maxSeriesPerMetric, Map<String, String> defaultLabels) {
		return new MetricRegistry(maxSeriesPerMetric, defaultLabels, (reason, message, metricName) -> warnings.add(new Warning(reason, message)), 1_000);
	}

	private static JsonNode vectors() throws Exception {
		return OBJECT_MAPPER.readTree(Files.readString(Path.of("..", "test-vectors", "histogram-v1.json")));
	}

	private static Map<Integer, Long> toBuckets(JsonNode node) {
		Map<Integer, Long> buckets = new HashMap<>();
		node.fields().forEachRemaining((entry) -> buckets.put(Integer.parseInt(entry.getKey()), entry.getValue().asLong()));
		return buckets;
	}

	private static Map<String, String> toLabels(JsonNode node) {
		Map<String, String> labels = new HashMap<>();
		node.fields().forEachRemaining((entry) -> labels.put(entry.getKey(), entry.getValue().asText()));
		return labels;
	}

	private static JsonNode toJson(IngestMetric point) {
		JsonNode node = OBJECT_MAPPER.valueToTree(point);
		((com.fasterxml.jackson.databind.node.ObjectNode) node).remove(List.of("start", "end"));
		return node;
	}

	@Test
	void bucketIndexMatchesVectors() throws Exception {
		for (JsonNode testCase : vectors().get("index").get("cases")) {
			double value = testCase.get("value").asDouble();
			MetricRegistry registry = newRegistry(1000);
			registry.histogram("v", null).record(value);
			IngestHistogram data = registry.collect(2_000).get(0).getHistogram();
			if (testCase.has("zero")) {
				assertEquals(1, data.getZero());
				assertTrue(data.getBuckets().isEmpty());
			} else {
				int index = testCase.get("index").asInt();
				assertEquals(index, HistogramBuckets.index(value), "value " + value);
				assertEquals(Map.of(String.valueOf(index), 1L), data.getBuckets());
				assertEquals(0, data.getZero());
			}
		}
	}

	@Test
	void representativeValueMatchesVectors() throws Exception {
		JsonNode representative = vectors().get("representative");
		double tolerance = representative.get("relativeTolerance").asDouble();
		for (JsonNode testCase : representative.get("cases")) {
			double expected = testCase.get("value").asDouble();
			double actual = HistogramBuckets.representative(testCase.get("index").asInt());
			assertTrue(Math.abs(actual - expected) / expected < tolerance, "index " + testCase.get("index"));
		}
	}

	@Test
	void collapseMatchesVectors() throws Exception {
		for (JsonNode testCase : vectors().get("collapse")) {
			Map<Integer, Long> actual = HistogramBuckets.collapse(toBuckets(testCase.get("input")), testCase.get("maxBuckets").asInt());
			assertEquals(new TreeMap<>(toBuckets(testCase.get("expected"))), new TreeMap<>(actual), testCase.get("name").asText());
		}
	}

	@Test
	void flushPayloadsMatchVectors() throws Exception {
		for (JsonNode testCase : vectors().get("flush")) {
			MetricRegistry registry = newRegistry(1000);
			for (JsonNode operation : testCase.get("operations")) {
				String name = operation.get("name").asText();
				Map<String, String> labels = toLabels(operation.get("labels"));
				switch (operation.get("op").asText()) {
					case "counter.add" -> registry.counter(name, labels).add(operation.get("value").asDouble());
					case "gauge.set" -> registry.gauge(name, labels).set(operation.get("value").asDouble());
					case "gauge.get" -> registry.gauge(name, labels);
					case "histogram.record" -> registry.histogram(name, labels).record(operation.get("value").asDouble());
					default -> throw new AssertionError(operation);
				}
			}
			List<JsonNode> actual = new ArrayList<>();
			registry.collect(2_000).forEach((point) -> actual.add(toJson(point)));
			List<JsonNode> expected = new ArrayList<>();
			testCase.get("expected").forEach(expected::add);
			Comparator<JsonNode> byIdentity = Comparator.comparing((JsonNode node) -> node.get("name").asText() + node.get("labels"));
			actual.sort(byIdentity);
			expected.sort(byIdentity);
			assertEquals(expected.size(), actual.size(), testCase.get("name").asText());
			for (int i = 0; i < expected.size(); i++) {
				assertTrue(expected.get(i).equals(NUMERIC_EQUALITY, actual.get(i)), testCase.get("name").asText() + ": expected " + expected.get(i) + " but was " + actual.get(i));
			}
		}
	}

	@Test
	void windowsFollowThePreviousCollectionAndEmptyWindowsSendNothing() {
		MetricRegistry registry = newRegistry(1000);
		registry.counter("hits", null).add();
		IngestMetric first = registry.collect(2_000).get(0);
		assertEquals(1_000, first.getStart());
		assertEquals(2_000, first.getEnd());
		assertEquals(1.0, first.getValue());
		assertTrue(registry.collect(3_000).isEmpty());
		registry.counter("hits", null).add(4);
		IngestMetric third = registry.collect(4_000).get(0);
		assertEquals(3_000, third.getStart());
		assertEquals(4.0, third.getValue());
	}

	@Test
	void aGaugeIsSentEveryWindowOnceSet() {
		MetricRegistry registry = newRegistry(1000);
		registry.gauge("temp", null);
		assertTrue(registry.collect(1_500).isEmpty());
		registry.gauge("temp", null).set(3);
		assertEquals(1, registry.collect(2_000).size());
		assertEquals(3.0, registry.collect(3_000).get(0).getValue());
	}

	@Test
	void theWindowNeverExceedsOneHour() {
		MetricRegistry registry = newRegistry(1000);
		registry.counter("hits", null).add();
		IngestMetric point = registry.collect(1_000 + 5 * 3_600_000L).get(0);
		assertEquals(3_600_000L, point.getEnd() - point.getStart());
	}

	@Test
	void sameNameAndLabelsShareState() {
		MetricRegistry registry = newRegistry(1000);
		Counter first = registry.counter("hits", Map.of("a", "1", "b", "2"));
		Counter second = registry.counter("hits", Map.of("b", "2", "a", "1"));
		assertSame(first, second);
		first.add(2);
		second.add(3);
		List<IngestMetric> points = registry.collect(2_000);
		assertEquals(1, points.size());
		assertEquals(5.0, points.get(0).getValue());
		assertNotSame(first, registry.counter("hits", Map.of("a", "other")));
	}

	@Test
	void labelSetsBeyondTheCapAreFoldedIntoTheOverflowSeriesWithOneWarning() {
		MetricRegistry registry = newRegistry(2);
		for (String user : List.of("a", "b", "c", "d")) {
			registry.counter("hits", Map.of("user", user)).add();
		}
		List<IngestMetric> points = registry.collect(2_000);
		assertEquals(3, points.size());
		IngestMetric overflow = points.stream().filter((point) -> point.getLabels().containsKey("__overflow__")).findFirst().orElseThrow();
		assertEquals(Map.of("__overflow__", "true"), overflow.getLabels());
		assertEquals(2.0, overflow.getValue());
		assertEquals(1, warnings.stream().filter((warning) -> warning.reason() == PrismError.Reason.METRIC_SERIES_OVERFLOW).count());
	}

	@Test
	void invalidNamesAndLabelsAreDroppedWithAWarningInsteadOfThrowing() {
		MetricRegistry registry = newRegistry(1000);
		registry.counter("1bad name", null).add();
		Map<String, String> labels = new HashMap<>();
		labels.put("", "x");
		labels.put("long", "v".repeat(257));
		labels.put("good", "yes");
		registry.counter("ok", labels).add();
		Map<String, String> tooMany = new HashMap<>();
		for (int i = 0; i < 20; i++) {
			tooMany.put("k" + i, "v");
		}
		registry.gauge("many", tooMany).set(1);
		List<IngestMetric> points = registry.collect(2_000);
		assertEquals(2, points.size());
		IngestMetric ok = points.stream().filter((point) -> point.getName().equals("ok")).findFirst().orElseThrow();
		assertEquals(Map.of("good", "yes"), ok.getLabels());
		IngestMetric many = points.stream().filter((point) -> point.getName().equals("many")).findFirst().orElseThrow();
		assertEquals(16, many.getLabels().size());
		assertTrue(warnings.size() >= 3);
	}

	@Test
	void aNameCannotChangeKind() {
		MetricRegistry registry = newRegistry(1000);
		registry.counter("x", null).add();
		registry.gauge("x", null).set(1);
		assertEquals(1, registry.collect(2_000).size());
		assertEquals(1, warnings.size());
	}

	@Test
	void negativeAndNonFiniteValuesAreIgnoredWithAWarning() {
		MetricRegistry registry = newRegistry(1000);
		registry.counter("c", null).add(-1);
		registry.gauge("g", null).set(Double.NaN);
		registry.histogram("h", null).record(Double.POSITIVE_INFINITY);
		assertTrue(registry.collect(2_000).isEmpty());
		assertEquals(3, warnings.size());
	}

	@Test
	void histogramTimersRecordMilliseconds() throws Exception {
		MetricRegistry registry = newRegistry(1000);
		Histogram histogram = registry.histogram("t", null);
		try (Histogram.Timer ignored = histogram.startTimer()) {
			Thread.sleep(5);
		}
		histogram.time(() -> {
		});
		assertEquals("done", histogram.timeResult(() -> "done"));
		try {
			histogram.time(() -> {
				throw new IllegalStateException("boom");
			});
		} catch (IllegalStateException expected) {
			assertEquals("boom", expected.getMessage());
		}
		IngestHistogram data = registry.collect(2_000).get(0).getHistogram();
		assertEquals(4, data.getCount());
		assertTrue(data.getMax() >= 5);
	}

	@Test
	void moreBucketsThanTheLimitAreCollapsed() {
		MetricRegistry registry = newRegistry(1000);
		Histogram histogram = registry.histogram("wide", null);
		for (int i = 0; i < 600; i++) {
			histogram.record(Math.pow(1.02, i - 100) * 0.999);
		}
		IngestHistogram data = registry.collect(2_000).get(0).getHistogram();
		assertEquals(512, data.getBuckets().size());
		assertEquals(600, data.getBuckets().values().stream().mapToLong(Long::longValue).sum());
	}

	@Test
	void concurrentUpdatesAreNotLost() throws Exception {
		MetricRegistry registry = newRegistry(1000);
		int threads = 8;
		int perThread = 20_000;
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		long[] collectedCounts = new long[1];
		AtomicBoolean finished = new AtomicBoolean();
		double[] collectedSum = new double[1];
		Thread collector = new Thread(() -> {
			while (!finished.get()) {
				for (IngestMetric point : registry.collect(System.currentTimeMillis())) {
					if (point.getKind() == IngestMetric.KindEnum.COUNTER) {
						collectedSum[0] += point.getValue();
					} else if (point.getKind() == IngestMetric.KindEnum.HISTOGRAM) {
						collectedCounts[0] += point.getHistogram().getCount();
					}
				}
			}
		});
		collector.start();
		for (int thread = 0; thread < threads; thread++) {
			executor.submit(() -> {
				start.await();
				for (int i = 0; i < perThread; i++) {
					registry.counter("hits", Map.of("shared", "yes")).add();
					registry.histogram("latency", null).record(i + 1);
				}
				return null;
			});
		}
		start.countDown();
		executor.shutdown();
		assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS));
		finished.set(true);
		collector.join();
		for (IngestMetric point : registry.collect(System.currentTimeMillis() + 1)) {
			if (point.getKind() == IngestMetric.KindEnum.COUNTER) {
				collectedSum[0] += point.getValue();
			} else if (point.getKind() == IngestMetric.KindEnum.HISTOGRAM) {
				collectedCounts[0] += point.getHistogram().getCount();
			}
		}
		assertEquals((double) threads * perThread, collectedSum[0]);
		assertEquals((long) threads * perThread, collectedCounts[0]);
	}

	@Test
	void defaultLabelsAreAddedAndCannotBeChanged() {
		MetricRegistry registry = newRegistry(10, Map.of("server", "lobby-1"));
		registry.counter("hits", Map.of("server", "other", "route", "/")).add();
		List<IngestMetric> points = registry.collect(2_000);
		assertEquals(Map.of("server", "lobby-1", "route", "/"), points.get(0).getLabels());
		assertEquals(List.of(PrismError.Reason.INVALID_METRIC), warnings.stream().map(Warning::reason).toList());
	}

	@Test
	void theOverflowKeyIsReservedForTheServer() {
		MetricRegistry registry = newRegistry(10);
		registry.counter("hits", Map.of("__overflow__", "true", "route", "/")).add();
		assertEquals(Map.of("route", "/"), registry.collect(2_000).get(0).getLabels());
		assertEquals(1, warnings.size());
	}

	@Test
	void aSampleIsSentOnceWithItsOwnWindow() {
		MetricRegistry registry = newRegistry(10);
		assertTrue(registry.sample("heap", Map.of(), 42.0, 2_000));
		List<IngestMetric> first = registry.collect(3_000);
		assertEquals(1, first.size());
		assertEquals(42.0, first.get(0).getValue().doubleValue());
		assertTrue(first.get(0).getEnd() > first.get(0).getStart());
		assertTrue(registry.collect(4_000).isEmpty());
	}

	@Test
	void samplesCountTowardsTheSeriesLimitOnlyWithinTheirWindow() {
		MetricRegistry registry = newRegistry(1);
		assertTrue(registry.sample("temp", Map.of("a", "1"), 1.0, 2_000));
		assertFalse(registry.sample("temp", Map.of("a", "2"), 2.0, 2_000));
		assertEquals(PrismError.Reason.METRIC_SERIES_OVERFLOW, warnings.get(0).reason());
		registry.collect(3_000);
		assertTrue(registry.sample("temp", Map.of("a", "2"), 2.0, 4_000));
	}

	@Test
	void aNonFiniteSampleIsDroppedWithAWarning() {
		MetricRegistry registry = newRegistry(10);
		assertFalse(registry.sample("temp", Map.of(), Double.NaN, 2_000));
		assertEquals(1, warnings.size());
		assertTrue(registry.collect(3_000).isEmpty());
	}
}
