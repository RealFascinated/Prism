package cc.fascinated.prism.analytics.ingest.clickhouse;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseTimestamps;
import cc.fascinated.prism.analytics.clickhouse.write.ClickHouseInserter;
import cc.fascinated.prism.analytics.ingest.commit.BatchKey;
import cc.fascinated.prism.analytics.ingest.model.MetricSeries;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics.ResolvedPoint;
import cc.fascinated.prism.analytics.ingest.validation.metric.ValidatedHistogram;
import cc.fascinated.prism.analytics.ingest.validation.metric.ValidatedMetric;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.security.crypto.HashUtils;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores the resolved metric points of one client batch in {@code metric_series}, {@code metric_samples} and
 * {@code metric_buckets}, one insert per table through ClickHouse's async insert buffer. The request is acknowledged
 * once ClickHouse has accepted the rows, not once they are written: ClickHouse writes the rows of every sender in a
 * table as one part after the buffer timeout, so a metric point is visible to queries and survives a ClickHouse crash
 * only after that, which is the price of far fewer parts and merges.
 */
@Component
public class MetricWriter {

	private final ClickHouseInserter inserter;
	private final JsonMapper jsonMapper;

	public MetricWriter(ClickHouseInserter inserter, JsonMapper jsonMapper) {
		this.inserter = inserter;
		this.jsonMapper = jsonMapper;
	}

	/**
	 * Hands the points and the series they belong to to ClickHouse. The series go first, so their buffer is flushed no
	 * later than the samples'. Each table gets its own token from the batch, so a client's retry of the batch is dropped
	 * by ClickHouse whether the first attempt is still buffered or already written; a retry that carries different
	 * points is a different insert and is stored.
	 *
	 * @param projectId  the tenant
	 * @param receivedAt server receive time, recorded as the series' last seen time
	 * @param resolved   the points with their series, at least one point
	 * @param batchKey   the key of the client batch
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take an insert, 503
	 *                      {@code server_busy} when every ingest connection is in use
	 */
	public void write(UUID projectId, Instant receivedAt, ResolvedMetrics resolved, BatchKey batchKey) {
		inserter.insertBuffered("metric_series", serializeSeries(projectId, receivedAt, resolved),
			tokenFor("metric_series", batchKey));
		inserter.insertBuffered("metric_samples", serializeSamples(projectId, resolved),
			tokenFor("metric_samples", batchKey));
		byte[] buckets = serializeBuckets(projectId, resolved);
		if (buckets.length > 0) {
			inserter.insertBuffered("metric_buckets", buckets, tokenFor("metric_buckets", batchKey));
		}
	}

	private static String tokenFor(String table, BatchKey batchKey) {
		return HashUtils.sha256Hex(table + ":" + batchKey.high() + "." + batchKey.low());
	}

	private byte[] serializeSeries(UUID projectId, Instant receivedAt, ResolvedMetrics resolved) {
		String project = projectId.toString();
		String seen = ClickHouseTimestamps.FORMATTER.format(receivedAt);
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
				generator.writeStringProperty("timestamp", ClickHouseTimestamps.FORMATTER.format(point.end()));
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
				String timestamp = ClickHouseTimestamps.FORMATTER.format(point.end());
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
