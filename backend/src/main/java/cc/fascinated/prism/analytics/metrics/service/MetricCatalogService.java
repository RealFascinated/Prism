package cc.fascinated.prism.analytics.metrics.service;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.service.MetricSeriesResolver;
import cc.fascinated.prism.analytics.metrics.dto.MetricCardinalityEntry;
import cc.fascinated.prism.analytics.metrics.dto.MetricCardinalityResponse;
import cc.fascinated.prism.analytics.metrics.dto.MetricLabelKey;
import cc.fascinated.prism.analytics.metrics.dto.MetricLabelValue;
import cc.fascinated.prism.analytics.metrics.dto.MetricLabelsResponse;
import cc.fascinated.prism.analytics.metrics.dto.MetricResponse;
import cc.fascinated.prism.analytics.metrics.dto.MetricSeriesResponse;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import cc.fascinated.prism.analytics.registry.config.RegistryProperties;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.validation.PropertyKeys;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Discovery for a project's metrics: which exist, which labels they carry and how many series they have, read from
 * {@code metric_series}. Reads need project VIEW. A series that was written to the overflow series of its metric is
 * not counted: the overflow series stands in for the series that did not fit.
 */
@Service
public class MetricCatalogService {

	private static final String OVERFLOW = "mapContains(labels, '" + MetricSeriesResolver.OVERFLOW_LABEL + "')";
	private static final String SERIES_COUNT = "uniqExactIf(fingerprint, NOT " + OVERFLOW + ") AS series_count";
	private static final String OVERFLOW_SINCE = "if(countIf(" + OVERFLOW + ") = 0, 0, "
		+ "toUnixTimestamp64Milli(minIf(first_seen, " + OVERFLOW + "))) AS overflow_since_ms";
	private static final String FIRST_SEEN = "toUnixTimestamp64Milli(min(first_seen)) AS first_seen_ms";
	private static final String LAST_SEEN = "toUnixTimestamp64Milli(max(last_seen)) AS last_seen_ms";

	private final AccessService accessService;
	private final QueryRunner queryRunner;
	private final RegistryProperties registryProperties;
	private final IngestProperties ingestProperties;

	public MetricCatalogService(AccessService accessService, QueryRunner queryRunner,
		RegistryProperties registryProperties, IngestProperties ingestProperties) {
		this.accessService = accessService;
		this.queryRunner = queryRunner;
		this.registryProperties = registryProperties;
		this.ingestProperties = ingestProperties;
	}

	/**
	 * Lists a project's metrics.
	 *
	 * @param userId    the acting user
	 * @param projectId the project
	 * @param prefix    only names starting with this text, ignoring case; {@code null} for all
	 * @param limit     most metrics to return, or {@code null} for the default
	 * @return the metrics in alphabetical order
	 * @throws ApiException 404 or 403 from the access check, 400 {@code invalid_query} for a bad prefix or limit, 503
	 *                      {@code query_unavailable} when ClickHouse cannot answer
	 */
	public List<MetricResponse> listMetrics(UUID userId, UUID projectId, String prefix, Integer limit) {
		UUID authorised = authorise(userId, projectId);
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", authorised.toString());
		parameters.put("limit", resolveLimit(limit));
		String prefixCondition = "";
		if (prefix != null && !prefix.isEmpty()) {
			if (prefix.length() > registryProperties.maxPrefixLength()) {
				throw invalid("prefix can be at most " + registryProperties.maxPrefixLength() + " characters");
			}
			parameters.put("prefix", prefix);
			prefixCondition = " AND startsWith(lowerUTF8(metric), lowerUTF8({prefix:String}))";
		}
		List<MetricResponse> metrics = new ArrayList<>();
		for (GenericRecord row : queryRunner.run("SELECT metric, toString(any(kind)) AS kind, " + SERIES_COUNT + ", "
			+ OVERFLOW_SINCE + ", " + FIRST_SEEN + ", " + LAST_SEEN + " FROM metric_series WHERE project_id = {projectId:UUID}"
			+ prefixCondition + " GROUP BY metric ORDER BY metric LIMIT {limit:UInt32}", parameters, Map.of())) {
			metrics.add(new MetricResponse(row.getString("metric"), row.getString("kind"), row.getLong("series_count"),
				row.getLong("overflow_since_ms") > 0, Instant.ofEpochMilli(row.getLong("first_seen_ms")),
				Instant.ofEpochMilli(row.getLong("last_seen_ms"))));
		}
		return metrics;
	}

	/**
	 * Lists the label keys of a metric with how many distinct values and series each has.
	 *
	 * @param userId    the acting user
	 * @param projectId the project
	 * @param metric    the metric name
	 * @return the metric's summary and its keys in alphabetical order
	 * @throws ApiException 404 {@code metric_not_found} when the project has no such metric, otherwise as
	 *                      {@link #listMetrics}
	 */
	public MetricLabelsResponse listLabels(UUID userId, UUID projectId, String metric) {
		UUID authorised = authorise(userId, projectId);
		Map<String, Object> parameters = scoped(authorised, metric);
		List<GenericRecord> summary = queryRunner.run("SELECT toString(any(kind)) AS kind, " + SERIES_COUNT + ", "
			+ OVERFLOW_SINCE + " FROM metric_series WHERE project_id = {projectId:UUID} AND metric = {metric:String} "
			+ "HAVING count() > 0", parameters, Map.of());
		if (summary.isEmpty()) {
			throw metricNotFound(metric);
		}
		parameters.put("limit", registryProperties.maxLimit());
		List<MetricLabelKey> keys = new ArrayList<>();
		for (GenericRecord row : queryRunner.run("SELECT key, uniqExact(value) AS value_count, "
			+ "uniqExact(fingerprint) AS series_count FROM metric_series "
			+ "ARRAY JOIN mapKeys(labels) AS key, mapValues(labels) AS value "
			+ "WHERE project_id = {projectId:UUID} AND metric = {metric:String} GROUP BY key ORDER BY key "
			+ "LIMIT {limit:UInt32}", parameters, Map.of())) {
			keys.add(new MetricLabelKey(row.getString("key"), row.getLong("value_count"), row.getLong("series_count")));
		}
		GenericRecord row = summary.getFirst();
		return new MetricLabelsResponse(metric, row.getString("kind"), row.getLong("series_count"),
			row.getLong("overflow_since_ms") > 0, keys);
	}

	/**
	 * Lists the values of one label of a metric, with how many series have each, the most series first.
	 *
	 * @param userId    the acting user
	 * @param projectId the project
	 * @param metric    the metric name
	 * @param key       the label key
	 * @param prefix    only values starting with this text, ignoring case; {@code null} for all
	 * @param limit     most values to return, or {@code null} for the default
	 * @return the values
	 * @throws ApiException 404 {@code metric_not_found} when the project has no such metric, 400
	 *                      {@code invalid_query} for a bad key, prefix or limit
	 */
	public List<MetricLabelValue> listLabelValues(UUID userId, UUID projectId, String metric, String key, String prefix,
		Integer limit) {
		UUID authorised = authorise(userId, projectId);
		if (!PropertyKeys.isValid(key, ingestProperties.maxPropertyKeyLength())) {
			throw invalid("key must be a label key from list_metric_labels");
		}
		Map<String, Object> parameters = scoped(authorised, metric);
		parameters.put("key", key);
		parameters.put("limit", resolveLimit(limit));
		String prefixCondition = "";
		if (prefix != null && !prefix.isEmpty()) {
			if (prefix.length() > registryProperties.maxPrefixLength()) {
				throw invalid("prefix can be at most " + registryProperties.maxPrefixLength() + " characters");
			}
			parameters.put("prefix", prefix);
			prefixCondition = " AND startsWith(lowerUTF8(value), lowerUTF8({prefix:String}))";
		}
		requireMetric(authorised, metric);
		List<MetricLabelValue> values = new ArrayList<>();
		for (GenericRecord row : queryRunner.run("SELECT value, uniqExact(fingerprint) AS series_count "
			+ "FROM metric_series ARRAY JOIN mapKeys(labels) AS key, mapValues(labels) AS value "
			+ "WHERE project_id = {projectId:UUID} AND metric = {metric:String} AND key = {key:String}" + prefixCondition
			+ " GROUP BY value ORDER BY series_count DESC, value LIMIT {limit:UInt32}", parameters, Map.of())) {
			values.add(new MetricLabelValue(row.getString("value"), row.getLong("series_count")));
		}
		return values;
	}

	/**
	 * Lists the series of a metric with their labels.
	 *
	 * @param userId    the acting user
	 * @param projectId the project
	 * @param metric    the metric name
	 * @param labels    only series whose labels have all of these values; {@code null} or empty for all
	 * @param limit     most series to return, or {@code null} for the default
	 * @return the series ordered by their labels
	 * @throws ApiException 404 {@code metric_not_found} when the project has no such metric, 400
	 *                      {@code invalid_query} for a bad label key or limit
	 */
	public List<MetricSeriesResponse> listSeries(UUID userId, UUID projectId, String metric,
		Map<String, String> labels, Integer limit) {
		UUID authorised = authorise(userId, projectId);
		Map<String, Object> parameters = scoped(authorised, metric);
		parameters.put("limit", resolveLimit(limit));
		StringBuilder conditions = new StringBuilder();
		int index = 0;
		for (Map.Entry<String, String> label : (labels == null ? Map.<String, String>of() : labels).entrySet()) {
			if (!PropertyKeys.isValid(label.getKey(), ingestProperties.maxPropertyKeyLength())) {
				throw invalid("label keys must be letters, digits and underscores, not starting with a digit");
			}
			parameters.put("labelKey" + index, label.getKey());
			parameters.put("labelValue" + index, label.getValue());
			conditions.append(" AND labels[{labelKey").append(index).append(":String}] = {labelValue").append(index)
				.append(":String}");
			index++;
		}
		requireMetric(authorised, metric);
		List<MetricSeriesResponse> series = new ArrayList<>();
		for (GenericRecord row : queryRunner.run("SELECT mapKeys(any(labels)) AS label_keys, "
			+ "mapValues(any(labels)) AS label_values, toString(any(kind)) AS kind, " + FIRST_SEEN + ", " + LAST_SEEN
			+ " FROM metric_series WHERE project_id = {projectId:UUID} AND metric = {metric:String}" + conditions
			+ " GROUP BY fingerprint ORDER BY toString(any(labels)), fingerprint LIMIT {limit:UInt32}", parameters,
			Map.of())) {
			List<?> keys = row.getList("label_keys");
			List<?> values = row.getList("label_values");
			Map<String, String> seriesLabels = new LinkedHashMap<>();
			for (int position = 0; position < keys.size(); position++) {
				seriesLabels.put(String.valueOf(keys.get(position)), String.valueOf(values.get(position)));
			}
			series.add(new MetricSeriesResponse(seriesLabels, row.getString("kind"),
				Instant.ofEpochMilli(row.getLong("first_seen_ms")), Instant.ofEpochMilli(row.getLong("last_seen_ms"))));
		}
		return series;
	}

	/**
	 * Summarises how close a project is to the series limits and which metrics use the most series.
	 *
	 * @param userId    the acting user
	 * @param projectId the project
	 * @param limit     most metrics in the top list, or {@code null} for the default
	 * @return the totals against the limits, and the top metrics by series count
	 * @throws ApiException 404 or 403 from the access check, 400 {@code invalid_query} for a bad limit
	 */
	public MetricCardinalityResponse cardinality(UUID userId, UUID projectId, Integer limit) {
		UUID authorised = authorise(userId, projectId);
		int topLimit = resolveLimit(limit);
		List<GenericRecord> rows = queryRunner.run("SELECT metric, toString(any(kind)) AS kind, " + SERIES_COUNT + ", "
			+ OVERFLOW_SINCE + " FROM metric_series WHERE project_id = {projectId:UUID} GROUP BY metric "
			+ "ORDER BY series_count DESC, metric", Map.of("projectId", authorised.toString()), Map.of());
		long projectSeries = 0;
		long overflowing = 0;
		List<MetricCardinalityEntry> top = new ArrayList<>();
		for (GenericRecord row : rows) {
			projectSeries += row.getLong("series_count");
			long overflowSince = row.getLong("overflow_since_ms");
			if (overflowSince > 0) {
				overflowing++;
			}
			if (top.size() < topLimit) {
				top.add(new MetricCardinalityEntry(row.getString("metric"), row.getString("kind"),
					row.getLong("series_count"), overflowSince > 0 ? Instant.ofEpochMilli(overflowSince) : null));
			}
		}
		return new MetricCardinalityResponse(projectSeries, ingestProperties.maxSeriesPerProject(),
			ingestProperties.maxSeriesPerMetric(), rows.size(), overflowing, top);
	}

	private UUID authorise(UUID userId, UUID projectId) {
		return accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW).project().getId();
	}

	private void requireMetric(UUID projectId, String metric) {
		List<GenericRecord> rows = queryRunner.run("SELECT 1 AS present FROM metric_series "
			+ "WHERE project_id = {projectId:UUID} AND metric = {metric:String} LIMIT 1",
			scoped(projectId, metric), Map.of());
		if (rows.isEmpty()) {
			throw metricNotFound(metric);
		}
	}

	private static Map<String, Object> scoped(UUID projectId, String metric) {
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("metric", metric);
		return parameters;
	}

	private int resolveLimit(Integer limit) {
		if (limit == null) {
			return registryProperties.defaultLimit();
		}
		if (limit < 1 || limit > registryProperties.maxLimit()) {
			throw invalid("limit must be between 1 and " + registryProperties.maxLimit());
		}
		return limit;
	}

	private static ApiException metricNotFound(String metric) {
		return new ApiException(HttpStatus.NOT_FOUND, "metric_not_found", "No metric named " + metric + " in this project");
	}

	private static ApiException invalid(String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_query", message);
	}
}
