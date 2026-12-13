package cc.fascinated.prism.support;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Builds metric points and ingest batches for tests. Every point takes its own end instant, so a test controls the
 * timestamps it later asserts on, and spans the same 10 second window the ingest tests expect.
 */
public final class MetricFixtures {

	/**
	 * Builds a point with no value, as a test for a missing value would send.
	 */
	public static Map<String, Object> point(String name, String kind, Map<String, String> labels, Instant end) {
		Map<String, Object> point = new LinkedHashMap<>();
		point.put("name", name);
		point.put("kind", kind);
		point.put("labels", labels);
		point.put("start", end.toEpochMilli() - 10_000);
		point.put("end", end.toEpochMilli());
		return point;
	}

	/**
	 * Builds a point with a value. A histogram point carries its value under {@code histogram}, every other kind under
	 * {@code value}; a null value leaves the key out entirely.
	 */
	public static Map<String, Object> point(String name, String kind, Map<String, String> labels, Instant end,
		Object value) {
		Map<String, Object> point = point(name, kind, labels, end);
		if (value != null) {
			point.put("histogram".equals(kind) ? "histogram" : "value", value);
		}
		return point;
	}

	public static Map<String, Object> counter(String name, Map<String, String> labels, Instant end, double value) {
		return point(name, "counter", labels, end, value);
	}

	public static Map<String, Object> gauge(String name, Map<String, String> labels, Instant end, double value) {
		return point(name, "gauge", labels, end, value);
	}

	/**
	 * Builds a histogram point from a value made by {@link #histogramValue}.
	 */
	public static Map<String, Object> histogram(String name, Map<String, String> labels, Instant end,
		Map<String, Object> histogram) {
		return point(name, "histogram", labels, end, histogram);
	}

	public static Map<String, Object> histogramValue(long count, double sum, double min, double max, long zero,
		Map<String, Long> buckets) {
		Map<String, Object> histogram = new LinkedHashMap<>();
		histogram.put("count", count);
		histogram.put("sum", sum);
		histogram.put("min", min);
		histogram.put("max", max);
		histogram.put("zero", zero);
		histogram.put("buckets", buckets);
		return histogram;
	}

	/**
	 * Builds the JSON body of an ingest batch carrying only metrics, with a fresh batch id.
	 */
	public static String batch(List<?> metrics) {
		return batch(UUID.randomUUID(), null, metrics);
	}

	/**
	 * Builds the JSON body of an ingest batch with a fixed id, for replay tests. A null list is left out of the body.
	 */
	public static String batch(UUID batchId, List<?> events, List<?> metrics) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("batch_id", batchId.toString());
		body.put("sent_at", Instant.now().toString());
		if (events != null) {
			body.put("events", events);
		}
		if (metrics != null) {
			body.put("metrics", metrics);
		}
		return TestJson.write(body);
	}
}
