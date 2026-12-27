package cc.fascinated.prism.analytics.ingest.validation.metric;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import cc.fascinated.prism.analytics.ingest.validation.EventRejection;
import cc.fascinated.prism.analytics.ingest.validation.EventValidator;
import cc.fascinated.prism.analytics.ingest.validation.RejectionCode;
import cc.fascinated.prism.analytics.ingest.validation.TimestampWindows;
import cc.fascinated.prism.common.validation.MetricNames;
import cc.fascinated.prism.common.validation.PropertyKeys;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Validates and normalises the metric points of a batch before they reach ClickHouse, for the same reason as
 * {@link EventValidator}: every point that survives this class is guaranteed to insert.
 */
@Component
public class MetricValidator {

	/** Label keys that start with this are reserved for the server, e.g. {@code __overflow__}. */
	private static final String RESERVED_LABEL_PREFIX = "__";

	private final IngestProperties properties;

	public MetricValidator(IngestProperties properties) {
		this.properties = properties;
	}

	/**
	 * Validates every point of a batch.
	 *
	 * @param metrics    the elements of the {@code metrics} array of the request
	 * @param receivedAt server time the request was received
	 * @param skew       {@code receivedAt - sent_at}; added to client times to correct the client clock
	 * @return accepted (normalised) and rejected points
	 */
	public MetricValidationResult validate(List<JsonNode> metrics, Instant receivedAt, Duration skew) {
		List<ValidatedMetric> accepted = new ArrayList<>(metrics.size());
		List<RejectedMetric> rejected = new ArrayList<>();
		for (int index = 0; index < metrics.size(); index++) {
			try {
				accepted.add(validateMetric(index, metrics.get(index), receivedAt, skew));
			} catch (EventRejection rejection) {
				rejected.add(new RejectedMetric(index, rejection.getCode().wireName(), rejection.getMessage()));
			}
		}
		return new MetricValidationResult(accepted, rejected);
	}

	private ValidatedMetric validateMetric(int index, JsonNode metric, Instant receivedAt, Duration skew) {
		if (!metric.isObject()) {
			throw new EventRejection(RejectionCode.INVALID_METRIC, "metric must be an object");
		}
		String name = validateName(metric.get("name"));
		MetricKind kind = validateKind(metric.get("kind"));
		TreeMap<String, String> labels = validateLabels(metric.get("labels"));
		Window window = validateWindow(metric.get("start"), metric.get("end"), receivedAt, skew);
		if (kind == MetricKind.HISTOGRAM) {
			ValidatedHistogram histogram = validateHistogram(metric.get("histogram"));
			return new ValidatedMetric(index, name, kind, labels, window.start(), window.end(), histogram.sum(), histogram);
		}
		double value = validateValue(metric.get("value"), kind);
		return new ValidatedMetric(index, name, kind, labels, window.start(), window.end(), value, null);
	}

	private String validateName(JsonNode node) {
		int maxLength = properties.maxMetricNameLength();
		if (node == null || !node.isString() || !MetricNames.isValid(node.stringValue(), maxLength)) {
			throw new EventRejection(RejectionCode.INVALID_METRIC_NAME,
				"name must match [A-Za-z_][A-Za-z0-9_.]* and be at most " + maxLength + " characters");
		}
		return node.stringValue();
	}

	private MetricKind validateKind(JsonNode node) {
		MetricKind kind = node != null && node.isString() ? MetricKind.fromWireName(node.stringValue()) : null;
		if (kind == null) {
			throw new EventRejection(RejectionCode.INVALID_METRIC_KIND, "kind must be counter, gauge or histogram");
		}
		return kind;
	}

	private TreeMap<String, String> validateLabels(JsonNode node) {
		TreeMap<String, String> labels = new TreeMap<>();
		if (node == null || node.isNull()) {
			return labels;
		}
		if (!node.isObject()) {
			throw new EventRejection(RejectionCode.INVALID_LABEL, "labels must be an object of strings");
		}
		if (node.size() > properties.maxLabelsPerMetric()) {
			throw new EventRejection(RejectionCode.TOO_MANY_LABELS,
				"more than " + properties.maxLabelsPerMetric() + " labels");
		}
		for (Map.Entry<String, JsonNode> entry : node.properties()) {
			String key = entry.getKey();
			if (!PropertyKeys.isValid(key, properties.maxPropertyKeyLength()) || key.startsWith(RESERVED_LABEL_PREFIX)) {
				throw new EventRejection(RejectionCode.INVALID_LABEL,
					"label key must match [A-Za-z_][A-Za-z0-9_]*, not start with __ and be at most "
						+ properties.maxPropertyKeyLength() + " characters");
			}
			JsonNode value = entry.getValue();
			if (!value.isString() || value.stringValue().length() > properties.maxLabelValueLength()) {
				throw new EventRejection(RejectionCode.INVALID_LABEL,
					"label " + key + " must be a string of at most " + properties.maxLabelValueLength() + " characters");
			}
			labels.put(key, value.stringValue());
		}
		return labels;
	}

	private Window validateWindow(JsonNode startNode, JsonNode endNode, Instant receivedAt, Duration skew) {
		if (!isEpochMillis(startNode) || !isEpochMillis(endNode)) {
			throw new EventRejection(RejectionCode.INVALID_WINDOW, "start and end must be epoch milliseconds");
		}
		Instant start;
		Instant end;
		try {
			start = Instant.ofEpochMilli(startNode.longValue()).plus(skew);
			end = Instant.ofEpochMilli(endNode.longValue()).plus(skew);
		} catch (ArithmeticException | DateTimeException exception) {
			throw new EventRejection(RejectionCode.INVALID_WINDOW, "the window is outside the accepted range");
		}
		if (!end.isAfter(start)) {
			throw new EventRejection(RejectionCode.INVALID_WINDOW, "end must be after start");
		}
		if (Duration.between(start, end).compareTo(properties.maxMetricWindow()) > 0) {
			throw new EventRejection(RejectionCode.INVALID_WINDOW,
				"the window is longer than " + properties.maxMetricWindow().toMinutes() + " minutes");
		}
		if (TimestampWindows.isOutside(end, receivedAt, properties)) {
			throw new EventRejection(RejectionCode.INVALID_WINDOW,
				"end is more than " + properties.maxTimestampAge().toDays() + " days in the past or more than "
					+ properties.maxTimestampFutureOffset().toHours() + " hour in the future");
		}
		return new Window(start, end);
	}

	private static boolean isEpochMillis(JsonNode node) {
		return node != null && node.isIntegralNumber() && node.canConvertToLong();
	}

	private double validateValue(JsonNode node, MetricKind kind) {
		if (node == null || !node.isNumber() || !Double.isFinite(node.doubleValue())) {
			throw new EventRejection(RejectionCode.INVALID_VALUE, "value must be a finite number");
		}
		if (kind == MetricKind.COUNTER && node.doubleValue() < 0) {
			throw new EventRejection(RejectionCode.INVALID_VALUE, "a counter value cannot be negative");
		}
		return node.doubleValue();
	}

	private ValidatedHistogram validateHistogram(JsonNode node) {
		if (node == null || !node.isObject()) {
			throw new EventRejection(RejectionCode.INVALID_HISTOGRAM, "histogram must be an object");
		}
		long count = unsignedField(node, "count");
		double sum = finiteField(node, "sum");
		double min = finiteField(node, "min");
		double max = finiteField(node, "max");
		long zero = unsignedField(node, "zero");
		if (count == 0) {
			throw new EventRejection(RejectionCode.INVALID_HISTOGRAM, "count must be at least 1");
		}
		if (min > max) {
			throw new EventRejection(RejectionCode.INVALID_HISTOGRAM, "min cannot be greater than max");
		}
		JsonNode bucketsNode = node.get("buckets");
		if (bucketsNode == null || bucketsNode.isNull()) {
			bucketsNode = null;
		} else if (!bucketsNode.isObject()) {
			throw new EventRejection(RejectionCode.INVALID_HISTOGRAM, "buckets must be an object");
		} else if (bucketsNode.size() > properties.maxHistogramBuckets()) {
			throw new EventRejection(RejectionCode.TOO_MANY_BUCKETS,
				"more than " + properties.maxHistogramBuckets() + " buckets");
		}
		TreeMap<Integer, Long> buckets = new TreeMap<>();
		long total = zero;
		if (bucketsNode != null) {
			for (Map.Entry<String, JsonNode> entry : bucketsNode.properties()) {
				int index = bucketIndex(entry.getKey());
				long bucketCount = unsignedValue(entry.getValue(), "bucket " + entry.getKey());
				if (bucketCount > 0) {
					buckets.put(index, bucketCount);
				}
				try {
					total = Math.addExact(total, bucketCount);
				} catch (ArithmeticException exception) {
					throw new EventRejection(RejectionCode.INVALID_HISTOGRAM, "the bucket counts are too large");
				}
			}
		}
		if (total != count) {
			throw new EventRejection(RejectionCode.INVALID_HISTOGRAM, "count must equal zero plus the bucket counts");
		}
		return new ValidatedHistogram(count, sum, min, max, zero, buckets);
	}

	private static int bucketIndex(String key) {
		int index;
		try {
			index = Integer.parseInt(key);
		} catch (NumberFormatException exception) {
			throw new EventRejection(RejectionCode.INVALID_HISTOGRAM, "bucket keys must be 32-bit integers");
		}
		if (!Integer.toString(index).equals(key)) {
			throw new EventRejection(RejectionCode.INVALID_HISTOGRAM, "bucket keys must be 32-bit integers");
		}
		return index;
	}

	private static long unsignedField(JsonNode histogram, String field) {
		return unsignedValue(histogram.get(field), field);
	}

	private static long unsignedValue(JsonNode node, String field) {
		if (node == null || !node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 0) {
			throw new EventRejection(RejectionCode.INVALID_HISTOGRAM, field + " must be a non-negative integer");
		}
		return node.longValue();
	}

	private static double finiteField(JsonNode histogram, String field) {
		JsonNode node = histogram.get(field);
		if (node == null || !node.isNumber() || !Double.isFinite(node.doubleValue())) {
			throw new EventRejection(RejectionCode.INVALID_HISTOGRAM, field + " must be a finite number");
		}
		return node.doubleValue();
	}

	private record Window(Instant start, Instant end) {
	}
}
