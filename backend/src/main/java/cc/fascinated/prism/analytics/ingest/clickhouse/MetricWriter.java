package cc.fascinated.prism.analytics.ingest.clickhouse;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseTimestamps;
import cc.fascinated.prism.analytics.clickhouse.write.EncodedRows;
import cc.fascinated.prism.analytics.ingest.commit.CommitTable;
import cc.fascinated.prism.analytics.ingest.commit.IngestBatch;
import cc.fascinated.prism.analytics.ingest.model.MetricSeries;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics.ResolvedPoint;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedHistogram;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.json.JsonMapper;

/**
 * Encodes the resolved metric points of one client batch as {@code JSONEachRow} rows of {@code metric_series},
 * {@code metric_samples} and {@code metric_buckets}, ready to be stored with the rows of other requests in one insert per
 * table.
 */
@Component
public class MetricWriter {

	private final JsonMapper jsonMapper;

	public MetricWriter(JsonMapper jsonMapper) {
		this.jsonMapper = jsonMapper;
	}

	/**
	 * Adds the rows of the points and of the series they belong to to a batch.
	 *
	 * @param batch      the batch to add the rows to
	 * @param projectId  the tenant
	 * @param receivedAt server receive time, recorded as the series' last seen time
	 * @param resolved   the points with their series, at least one point
	 * @return the batch
	 */
	public IngestBatch encode(IngestBatch batch, UUID projectId, Instant receivedAt, ResolvedMetrics resolved) {
		return batch
			.with(CommitTable.METRIC_SERIES, rowsOf(serializeSeries(projectId, receivedAt, resolved),
				resolved.series().size()))
			.with(CommitTable.METRIC_SAMPLES, rowsOf(serializeSamples(projectId, resolved), resolved.points().size()))
			.with(CommitTable.METRIC_BUCKETS, bucketRows(projectId, resolved));
	}

	private EncodedRows bucketRows(UUID projectId, ResolvedMetrics resolved) {
		byte[] body = serializeBuckets(projectId, resolved);
		int rows = 0;
		for (byte character : body) {
			if (character == '\n') {
				rows++;
			}
		}
		return rowsOf(body, rows);
	}

	private static EncodedRows rowsOf(byte[] body, int rows) {
		return new EncodedRows(body, body.length, rows);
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
