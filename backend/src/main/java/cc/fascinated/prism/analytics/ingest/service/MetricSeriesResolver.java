package cc.fascinated.prism.analytics.ingest.service;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseFailures;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.dto.RejectedMetric;
import cc.fascinated.prism.analytics.ingest.model.MetricSeries;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics;
import cc.fascinated.prism.analytics.ingest.model.ResolvedMetrics.ResolvedPoint;
import cc.fascinated.prism.analytics.ingest.validation.MetricFingerprints;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.ingest.validation.RejectionCode;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedMetric;
import cc.fascinated.prism.analytics.metrics.service.MetricKindRegistry;
import cc.fascinated.prism.common.exception.ApiException;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Decides which series each point of a batch is stored under and enforces the series limits. A point whose series
 * does not exist yet creates it, unless its metric or its project is at the limit; then the point is merged into the
 * {@code __overflow__=true} series of its metric, so totals stay right and the number of series stays bounded. A point
 * carrying a managed label is refused instead, because folding it into the overflow series would lose which entity it
 * belonged to.
 */
@Service
public class MetricSeriesResolver {

	public static final String OVERFLOW_LABEL = "__overflow__";

	static final int ACTIVE_WINDOW_DAYS = 14;

	private static final Logger LOGGER = LoggerFactory.getLogger(MetricSeriesResolver.class);
	private static final String EXISTING_SERIES = "SELECT DISTINCT metric, toString(fingerprint) AS fingerprint, "
		+ "toString(kind) AS kind FROM metric_series WHERE project_id = {project:UUID} AND (metric, fingerprint) IN "
		+ "(SELECT arrayJoin(arrayZip({metrics:Array(String)}, {fingerprints:Array(UInt64)})))";
	private static final String SERIES_COUNTS = "SELECT metric, grouping(metric) AS is_project, "
		+ "uniqExact(fingerprint) AS series_count FROM metric_series WHERE project_id = {project:UUID} "
		+ "AND NOT mapContains(labels, '" + OVERFLOW_LABEL + "') "
		+ "AND last_seen >= now64(3) - toIntervalDay(" + ACTIVE_WINDOW_DAYS + ") "
		+ "GROUP BY GROUPING SETS ((metric), ()) HAVING is_project = 1 OR metric IN {names:Array(String)}";
	private static final String INGEST_UNAVAILABLE = "ingest_unavailable";
	private static final String INGEST_DETAIL = "The data could not be saved. Try again with the same batch_id.";

	private final Client client;
	private final IngestProperties properties;
	private final MetricKindRegistry kindRegistry;
	private final KnownSeriesCache knownSeries;

	public MetricSeriesResolver(Client client, IngestProperties properties, MetricKindRegistry kindRegistry,
		KnownSeriesCache knownSeries) {
		this.client = client;
		this.properties = properties;
		this.kindRegistry = kindRegistry;
		this.knownSeries = knownSeries;
	}

	/**
	 * Assigns every point to a series. Series that are not remembered are read with one query for the whole batch; the
	 * current series counts are read only when the batch has a new series. Batches that run at the same time do not see
	 * each other's new series, so the limits can be exceeded by the size of one batch.
	 *
	 * @param projectId the project the points belong to
	 * @param points    validated points, may be empty
	 * @param managedLabelKeys the label keys whose values name registered entities; a point carrying one is refused over the limit
	 * @return the points with their series
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot answer, 503 {@code server_busy}
	 *                      when every ingest connection is in use
	 */
	public ResolvedMetrics resolve(UUID projectId, List<ValidatedMetric> points, Set<String> managedLabelKeys) {
		if (points.isEmpty()) {
			return new ResolvedMetrics(List.of(), List.of(), 0, List.of());
		}
		List<Fingerprinted> ordered = new ArrayList<>(points.size());
		for (ValidatedMetric point : points) {
			Fingerprinted entry = new Fingerprinted(point, MetricFingerprints.of(point.name(), point.labels()));
			ordered.add(entry);
		}
		Known known = readKnown(projectId, ordered);
		Map<String, MetricKind> registered = registerNewMetrics(projectId, ordered, known);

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
			MetricKind registeredKind = registered.get(point.name());
			if (registeredKind != null && registeredKind != point.kind()) {
				rejected.add(new RejectedMetric(point.index(), RejectionCode.KIND_CONFLICT.wireName(),
					"this metric was already reported as a " + registeredKind.wireName()));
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
			if (carriesManagedLabel(point, managedLabelKeys)) {
				rejected.add(new RejectedMetric(point.index(), RejectionCode.MANAGED_SERIES_LIMIT.wireName(),
					"The series limit of this metric or project is reached"));
				continue;
			}
			TreeMap<String, String> overflowLabels = new TreeMap<>(Map.of(OVERFLOW_LABEL, "true"));
			long overflowFingerprint = MetricFingerprints.of(point.name(), overflowLabels);
			series.putIfAbsent(overflowFingerprint,
				new MetricSeries(point.name(), overflowFingerprint, point.kind(), overflowLabels));
			overflowed++;
			resolved.add(new ResolvedPoint(point, overflowFingerprint));
		}
		Collection<MetricSeries> touched = series.values();
		return new ResolvedMetrics(resolved, touched, overflowed, rejected);
	}

	/**
	 * Fixes the kind of every metric that has a series new to the batch, so one metric never has series of several
	 * kinds. The first point of a name in the batch proposes the kind; a name that is registered already keeps its
	 * kind, also against a concurrent batch. Series that exist already are not checked: they are the metrics registered
	 * before, or by an earlier batch.
	 *
	 * @return the registered kind of each metric that has a new series
	 */
	private Map<String, MetricKind> registerNewMetrics(UUID projectId, List<Fingerprinted> entries, Known known) {
		Map<String, MetricKind> proposed = new LinkedHashMap<>();
		for (Fingerprinted entry : entries) {
			if (!known.kindByFingerprint().containsKey(entry.fingerprint())) {
				proposed.putIfAbsent(entry.point().name(), entry.point().kind());
			}
		}
		return proposed.isEmpty() ? Map.of() : kindRegistry.establish(projectId, proposed);
	}

	/**
	 * Reads which of the batch's series exist, skipping the series {@link KnownSeriesCache} remembers, so a batch of
	 * remembered series sends no query at all. The series counts that enforce the limits are read with a second query,
	 * once for every metric and the project, only when at least one series of the batch is new, because only a new
	 * series is checked against a limit. Only series seen within the last {@value #ACTIVE_WINDOW_DAYS} days are counted,
	 * so series that stopped reporting free their place, while the existence lookup still returns every stored series: a
	 * series that reappears keeps its identity and is not checked against a limit. The writer stamps {@code last_seen} on
	 * every series of every batch, which makes a reappearing series active again. The overflow series is left out of the
	 * counts so it never uses up the limit. The generation is read before the first lookup, so a series deleted while
	 * the lookup runs is not remembered.
	 */
	private Known readKnown(UUID projectId, List<Fingerprinted> entries) {
		long generation = knownSeries.generation();
		Set<Long> distinctFingerprints = new HashSet<>();
		List<String> metrics = new ArrayList<>();
		List<BigInteger> fingerprints = new ArrayList<>();
		Map<Long, MetricKind> kinds = new HashMap<>();
		for (Fingerprinted entry : entries) {
			if (distinctFingerprints.add(entry.fingerprint())) {
				MetricKind remembered = knownSeries.kindOf(projectId, entry.point().name(), entry.fingerprint());
				if (remembered != null) {
					kinds.put(entry.fingerprint(), remembered);
				} else {
					metrics.add(entry.point().name());
					fingerprints.add(new BigInteger(Long.toUnsignedString(entry.fingerprint())));
				}
			}
		}
		if (!metrics.isEmpty()) {
			for (GenericRecord row : queryAll(EXISTING_SERIES, Map.of("project", projectId, "metrics", metrics,
				"fingerprints", fingerprints))) {
				long fingerprint = Long.parseUnsignedLong(row.getString("fingerprint"));
				MetricKind kind = MetricKind.fromWireName(row.getString("kind"));
				kinds.put(fingerprint, kind);
				knownSeries.remember(generation, projectId, row.getString("metric"), fingerprint, kind);
			}
		}
		Set<String> newNames = new LinkedHashSet<>();
		for (Fingerprinted entry : entries) {
			if (!kinds.containsKey(entry.fingerprint())) {
				newNames.add(entry.point().name());
			}
		}
		if (newNames.isEmpty()) {
			return new Known(kinds, Map.of(), 0);
		}
		Map<String, Long> perMetric = new HashMap<>();
		long inProject = 0;
		for (GenericRecord row : queryAll(SERIES_COUNTS, Map.of("project", projectId, "names", List.copyOf(newNames)))) {
			if (row.getInteger("is_project") == 1) {
				inProject = row.getLong("series_count");
			} else {
				perMetric.put(row.getString("metric"), row.getLong("series_count"));
			}
		}
		return new Known(kinds, perMetric, inProject);
	}

	private List<GenericRecord> queryAll(String sql, Map<String, Object> parameters) {
		try {
			return client.queryAll(sql, parameters);
		} catch (Exception exception) {
			throw ClickHouseFailures.toApiException(LOGGER, "ClickHouse ingest pool exhausted",
				"ClickHouse series lookup failed", INGEST_UNAVAILABLE, INGEST_DETAIL, exception);
		}
	}

	private static boolean carriesManagedLabel(ValidatedMetric point, Set<String> managedLabelKeys) {
		return point.labels().keySet().stream().anyMatch(managedLabelKeys::contains);
	}

	private record Fingerprinted(ValidatedMetric point, long fingerprint) {
	}

	private record Known(Map<Long, MetricKind> kindByFingerprint, Map<String, Long> seriesPerMetric,
		long seriesInProject) {
	}
}
