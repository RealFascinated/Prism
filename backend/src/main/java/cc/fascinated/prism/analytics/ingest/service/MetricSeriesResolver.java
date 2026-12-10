package cc.fascinated.prism.analytics.ingest.service;

import cc.fascinated.prism.analytics.clickhouse.ClickHouseFailures;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import cc.fascinated.prism.analytics.ingest.model.MetricSeries;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics.ResolvedPoint;
import cc.fascinated.prism.analytics.ingest.validation.MetricFingerprints;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.RejectionCode;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.common.exception.ApiException;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Decides which series each point of a batch is stored under and enforces the series limits. A point whose series
 * does not exist yet creates it, unless its metric or its project is at the limit; then the point is merged into the
 * {@code __overflow__=true} series of its metric, so totals stay right and the number of series stays bounded.
 */
@Service
public class MetricSeriesResolver {

	public static final String OVERFLOW_LABEL = "__overflow__";

	private static final Logger LOGGER = LoggerFactory.getLogger(MetricSeriesResolver.class);
	private static final String EXISTING = "existing";
	private static final String METRIC_COUNT = "metric_count";
	private static final String PROJECT_COUNT = "project_count";

	private final Client client;
	private final IngestProperties properties;

	public MetricSeriesResolver(Client client, IngestProperties properties) {
		this.client = client;
		this.properties = properties;
	}

	/**
	 * Assigns every point to a series. Existing series and the current series counts are read with one query for the
	 * whole batch. Batches that run at the same time do not see each other's new series, so the limits can be
	 * exceeded by the size of one batch.
	 *
	 * @param projectId the project the points belong to
	 * @param points    validated points, may be empty
	 * @return the points with their series
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot answer, 503 {@code server_busy}
	 *                      when every ingest connection is in use
	 */
	public ResolvedMetrics resolve(UUID projectId, List<ValidatedMetric> points) {
		if (points.isEmpty()) {
			return new ResolvedMetrics(List.of(), List.of(), 0, List.of());
		}
		List<Fingerprinted> ordered = new ArrayList<>(points.size());
		for (ValidatedMetric point : points) {
			Fingerprinted entry = new Fingerprinted(point, MetricFingerprints.of(point.name(), point.labels()));
			ordered.add(entry);
		}
		Known known = readKnown(projectId, ordered);

		Map<Long, MetricSeries> series = new LinkedHashMap<>();
		Map<String, Integer> createdByMetric = new HashMap<>();
		int createdInProject = 0;
		int overflowed = 0;
		List<ResolvedPoint> resolved = new ArrayList<>(points.size());
		List<RejectedMetric> rejected = new ArrayList<>();
		for (Fingerprinted entry : ordered) {
			ValidatedMetric point = entry.point();
			MetricKind knownKind = known.kindByFingerprint().get(entry.fingerprint());
			MetricSeries batchSeries = series.get(entry.fingerprint());
			if (knownKind == null && batchSeries != null) {
				knownKind = batchSeries.kind();
			}
			if (knownKind != null) {
				if (knownKind != point.kind()) {
					rejected.add(new RejectedMetric(point.index(), RejectionCode.KIND_CONFLICT.wireName(),
						"this series was already reported as a " + knownKind.wireName()));
					continue;
				}
				series.putIfAbsent(entry.fingerprint(),
					new MetricSeries(point.name(), entry.fingerprint(), point.kind(), point.labels()));
				resolved.add(new ResolvedPoint(point, entry.fingerprint()));
				continue;
			}
			int metricSeriesCount = known.seriesPerMetric().getOrDefault(point.name(), 0L).intValue()
				+ createdByMetric.getOrDefault(point.name(), 0);
			int projectSeriesCount = (int) known.seriesInProject() + createdInProject;
			if (metricSeriesCount < properties.maxSeriesPerMetric()
				&& projectSeriesCount < properties.maxSeriesPerProject()) {
				series.put(entry.fingerprint(),
					new MetricSeries(point.name(), entry.fingerprint(), point.kind(), point.labels()));
				createdByMetric.merge(point.name(), 1, Integer::sum);
				createdInProject++;
				resolved.add(new ResolvedPoint(point, entry.fingerprint()));
				continue;
			}
			TreeMap<String, String> overflowLabels = new TreeMap<>(Map.of(OVERFLOW_LABEL, "true"));
			long overflowFingerprint = MetricFingerprints.of(point.name(), overflowLabels);
			MetricSeries overflowSeries = series.get(overflowFingerprint);
			if (overflowSeries != null && overflowSeries.kind() != point.kind()) {
				rejected.add(new RejectedMetric(point.index(), RejectionCode.KIND_CONFLICT.wireName(),
					"the overflow series of this metric was already reported as a " + overflowSeries.kind().wireName()));
				continue;
			}
			series.putIfAbsent(overflowFingerprint,
				new MetricSeries(point.name(), overflowFingerprint, point.kind(), overflowLabels));
			overflowed++;
			resolved.add(new ResolvedPoint(point, overflowFingerprint));
		}
		Collection<MetricSeries> touched = series.values();
		return new ResolvedMetrics(resolved, touched, overflowed, rejected);
	}

	/**
	 * Reads, in one query, which of the batch's series exist and how many series the project and each metric of the
	 * batch have. The overflow series is left out of the counts so it never uses up the limit.
	 */
	private Known readKnown(UUID projectId, List<Fingerprinted> entries) {
		Set<String> pairs = new LinkedHashSet<>();
		Set<String> names = new LinkedHashSet<>();
		for (Fingerprinted entry : entries) {
			pairs.add("('" + entry.point().name() + "', " + Long.toUnsignedString(entry.fingerprint()) + ")");
			names.add("'" + entry.point().name() + "'");
		}
		String project = "project_id = '" + projectId + "'";
		String notOverflow = "NOT mapContains(labels, '" + OVERFLOW_LABEL + "')";
		String sql = "SELECT '" + EXISTING + "' AS part, metric, toString(fingerprint) AS fingerprint, "
			+ "toString(kind) AS kind, toUInt64(0) AS series_count FROM metric_series WHERE " + project
			+ " AND (metric, fingerprint) IN (" + String.join(", ", pairs) + ") "
			+ "UNION ALL SELECT '" + METRIC_COUNT + "', metric, '0', '', uniqExact(fingerprint) FROM metric_series "
			+ "WHERE " + project + " AND metric IN (" + String.join(", ", names) + ") AND " + notOverflow
			+ " GROUP BY metric "
			+ "UNION ALL SELECT '" + PROJECT_COUNT + "', '', '0', '', uniqExact(fingerprint) FROM metric_series "
			+ "WHERE " + project + " AND " + notOverflow;
		List<GenericRecord> rows;
		try {
			rows = client.queryAll(sql);
		} catch (Exception exception) {
			if (ClickHouseFailures.isPoolExhausted(exception)) {
				LOGGER.warn("ClickHouse ingest pool exhausted");
				throw ApiException.serverBusy(exception);
			}
			LOGGER.error("ClickHouse series lookup failed", exception);
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ingest_unavailable",
				"The data could not be saved. Try again with the same batch_id.", exception);
		}
		Map<Long, MetricKind> kinds = new HashMap<>();
		Map<String, Long> perMetric = new HashMap<>();
		long inProject = 0;
		for (GenericRecord row : rows) {
			switch (row.getString("part")) {
				case EXISTING -> kinds.put(Long.parseUnsignedLong(row.getString("fingerprint")),
					MetricKind.fromWireName(row.getString("kind")));
				case METRIC_COUNT -> perMetric.put(row.getString("metric"), row.getLong("series_count"));
				default -> inProject = row.getLong("series_count");
			}
		}
		return new Known(kinds, perMetric, inProject);
	}

	private record Fingerprinted(ValidatedMetric point, long fingerprint) {
	}

	private record Known(Map<Long, MetricKind> kindByFingerprint, Map<String, Long> seriesPerMetric,
		long seriesInProject) {
	}
}
