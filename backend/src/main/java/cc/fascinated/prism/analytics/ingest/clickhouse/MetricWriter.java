package cc.fascinated.prism.analytics.ingest.clickhouse;

import cc.fascinated.prism.analytics.clickhouse.ClickHouseInserter;
import cc.fascinated.prism.analytics.ingest.model.MetricSeries;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics.ResolvedPoint;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedHistogram;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.security.HashUtils;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes the resolved metric points of one client batch to {@code metric_series}, {@code metric_samples} and
 * {@code metric_buckets}, one deduplicated insert per table. The series go first and are inserted durably (the call returns after the flush, which
 * is held only briefly so concurrent requests share a part), so
 * they are stored and visible to later requests before the samples are accepted and no sample is ever stored without its series row. The samples and
 * buckets follow through the async buffer, which acknowledges them before they are flushed. If an insert is rejected
 * the client retries the same batch, and the tables that already took their rows drop them as replays.
 */
@Component
public class MetricWriter {

	private static final DateTimeFormatter DATE_TIME_FORMAT =
		DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneOffset.UTC);

	private final ClickHouseInserter inserter;
	private final JsonMapper jsonMapper;

	public MetricWriter(ClickHouseInserter inserter, JsonMapper jsonMapper) {
		this.inserter = inserter;
		this.jsonMapper = jsonMapper;
	}

	/**
	 * Stores the points and the series they belong to.
	 *
	 * @param projectId          the tenant
	 * @param receivedAt         server receive time, recorded as the series' last seen time
	 * @param resolved           the points with their series, at least one point
	 * @param deduplicationToken token of the batch; each table derives its own from it
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take an insert, 503
	 *                      {@code server_busy} when every ingest connection is in use
	 */
	public void write(UUID projectId, Instant receivedAt, ResolvedMetrics resolved, String deduplicationToken) {
		inserter.insertDurably("metric_series", serializeSeries(projectId, receivedAt, resolved),
			tokenFor("metric_series", deduplicationToken));
		inserter.insert("metric_samples", serializeSamples(projectId, resolved),
			tokenFor("metric_samples", deduplicationToken));
		byte[] buckets = serializeBuckets(projectId, resolved);
		if (buckets.length > 0) {
			inserter.insert("metric_buckets", buckets, tokenFor("metric_buckets", deduplicationToken));
		}
	}

	private static String tokenFor(String table, String deduplicationToken) {
		return HashUtils.sha256Hex(table + ":" + deduplicationToken);
	}

	private byte[] serializeSeries(UUID projectId, Instant receivedAt, ResolvedMetrics resolved) {
		String project = projectId.toString();
		String seen = DATE_TIME_FORMAT.format(receivedAt);
		ByteArrayOutputStream body = new ByteArrayOutputStream(resolved.series().size() * 160);
		try (JsonGenerator generator = jsonMapper.createGenerator(body)) {
			for (MetricSeries series : resolved.series()) {
				generator.writeStartObject();
				generator.writeStringProperty("project_id", project);
				generator.writeStringProperty("metric", series.metric());
				generator.writeStringProperty("fingerprint", Long.toUnsignedString(series.fingerprint()));
				generator.writeStringProperty("kind", series.kind().wireName());
				generator.writeName("labels");
				generator.writeStartObject();
				for (Map.Entry<String, String> label : series.labels().entrySet()) {
					generator.writeStringProperty(label.getKey(), label.getValue());
				}
				generator.writeEndObject();
				generator.writeStringProperty("first_seen", seen);
				generator.writeStringProperty("last_seen", seen);
				generator.writeEndObject();
				generator.writeRaw('\n');
			}
		}
		return body.toByteArray();
	}

	private byte[] serializeSamples(UUID projectId, ResolvedMetrics resolved) {
		String project = projectId.toString();
		ByteArrayOutputStream body = new ByteArrayOutputStream(resolved.points().size() * 160);
		try (JsonGenerator generator = jsonMapper.createGenerator(body)) {
			for (ResolvedPoint resolvedPoint : resolved.points()) {
				ValidatedMetric point = resolvedPoint.metric();
				ValidatedHistogram histogram = point.histogram();
				generator.writeStartObject();
				generator.writeStringProperty("project_id", project);
				generator.writeStringProperty("metric", point.name());
				generator.writeStringProperty("fingerprint", Long.toUnsignedString(resolvedPoint.fingerprint()));
				generator.writeStringProperty("timestamp", DATE_TIME_FORMAT.format(point.end()));
				generator.writeNumberProperty("duration_ms", Duration.between(point.start(), point.end()).toMillis());
				generator.writeNumberProperty("value", point.value());
				generator.writeNumberProperty("count", histogram == null ? 1 : histogram.count());
				generator.writeNumberProperty("zero_count", histogram == null ? 0 : histogram.zero());
				generator.writeNumberProperty("min", histogram == null ? point.value() : histogram.min());
				generator.writeNumberProperty("max", histogram == null ? point.value() : histogram.max());
				generator.writeEndObject();
				generator.writeRaw('\n');
			}
		}
		return body.toByteArray();
	}

	private byte[] serializeBuckets(UUID projectId, ResolvedMetrics resolved) {
		String project = projectId.toString();
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		try (JsonGenerator generator = jsonMapper.createGenerator(body)) {
			for (ResolvedPoint resolvedPoint : resolved.points()) {
				ValidatedMetric point = resolvedPoint.metric();
				if (point.histogram() == null) {
					continue;
				}
				String fingerprint = Long.toUnsignedString(resolvedPoint.fingerprint());
				String timestamp = DATE_TIME_FORMAT.format(point.end());
				for (Map.Entry<Integer, Long> bucket : point.histogram().buckets().entrySet()) {
					generator.writeStartObject();
					generator.writeStringProperty("project_id", project);
					generator.writeStringProperty("metric", point.name());
					generator.writeStringProperty("fingerprint", fingerprint);
					generator.writeStringProperty("timestamp", timestamp);
					generator.writeNumberProperty("idx", bucket.getKey());
					generator.writeNumberProperty("count", bucket.getValue());
					generator.writeEndObject();
					generator.writeRaw('\n');
				}
			}
		}
		return body.toByteArray();
	}
}
