package cc.fascinated.prism.analytics.clickhouse.maintenance;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The WHERE conditions that select one metric's points of a project, optionally only of the series with given label
 * values and inside a time range {@code [from, to)}. The series are resolved to fingerprints through
 * {@code metric_series}, because the point tables carry no labels. The raw tables are cut by {@code timestamp}, the
 * rollups by the start of their window.
 *
 * @param rawCondition the condition for {@code metric_samples} and {@code metric_buckets}
 * @param rollupCondition the condition for the rollup tables
 * @param parameters the query parameters both conditions use
 */
public record MetricDataFilter(String rawCondition, String rollupCondition, Map<String, Object> parameters) {

	/**
	 * Builds the filter. Label keys must already be validated.
	 *
	 * @param projectId the authorised project
	 * @param metric the metric name
	 * @param from inclusive start of the range, or {@code null} for no lower bound
	 * @param to exclusive end of the range, or {@code null} for no upper bound
	 * @param labels label values every selected series must have, may be empty
	 * @return the filter
	 */
	public static MetricDataFilter of(UUID projectId, String metric, Instant from, Instant to,
		Map<String, String> labels) {
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("metric", metric);
		StringBuilder base = new StringBuilder("project_id = {projectId:UUID} AND metric = {metric:String}");
		if (!labels.isEmpty()) {
			base.append(" AND fingerprint IN (SELECT fingerprint FROM metric_series WHERE project_id = {projectId:UUID} "
				+ "AND metric = {metric:String}");
			int index = 0;
			for (Map.Entry<String, String> label : labels.entrySet()) {
				parameters.put("labelKey" + index, label.getKey());
				parameters.put("labelValue" + index, label.getValue());
				base.append(" AND mapContains(labels, {labelKey").append(index).append(":String}) AND labels[{labelKey")
					.append(index).append(":String}] = {labelValue").append(index).append(":String}");
				index++;
			}
			base.append(")");
		}
		StringBuilder raw = new StringBuilder(base);
		StringBuilder rollup = new StringBuilder(base);
		if (from != null) {
			parameters.put("fromMillis", from.toEpochMilli());
			raw.append(" AND toUnixTimestamp64Milli(timestamp) >= {fromMillis:Int64}");
			rollup.append(" AND toUnixTimestamp(start) * 1000 >= {fromMillis:Int64}");
		}
		if (to != null) {
			parameters.put("toMillis", to.toEpochMilli());
			raw.append(" AND toUnixTimestamp64Milli(timestamp) < {toMillis:Int64}");
			rollup.append(" AND toUnixTimestamp(start) * 1000 < {toMillis:Int64}");
		}
		return new MetricDataFilter(raw.toString(), rollup.toString(), parameters);
	}
}
