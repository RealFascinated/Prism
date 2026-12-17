package cc.fascinated.prism.analytics.clickhouse.maintenance;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Bulk deletes of a project's stored metric data. A metric lives in {@code metric_series}, the raw
 * {@code metric_samples} and {@code metric_buckets}, and the 5 minute, hourly and daily rollups of both; they share
 * the project, metric and series fingerprint, so one deletion has to cover them all. Every statement is a synchronous
 * mutation and takes its values as query parameters.
 */
@Component
public class MetricDataMaintenance {

	private static final List<String> RAW_TABLES = List.of("metric_samples", "metric_buckets");
	private static final List<String> ROLLUP_TABLES = List.of("metric_samples_5m", "metric_samples_1h",
		"metric_samples_1d", "metric_buckets_5m", "metric_buckets_1h", "metric_buckets_1d");

	private final ClickHouseMutations mutations;

	public MetricDataMaintenance(ClickHouseMutations mutations) {
		this.mutations = mutations;
	}

	/**
	 * Deletes metrics completely: their series, points and rollups.
	 *
	 * @param projectId the project
	 * @param metrics the metric names to delete
	 */
	public void deleteMetrics(UUID projectId, List<String> metrics) {
		Map<String, Object> parameters = Map.of("projectId", projectId.toString(), "metrics", metrics);
		for (String table : tables(true)) {
			mutations.run("ALTER TABLE " + table
				+ " DELETE WHERE project_id = {projectId:UUID} AND metric IN {metrics:Array(String)}", parameters);
		}
	}

	/**
	 * Deletes the points of a selection from the raw tables and the rollups, keeping the series. A rollup row goes
	 * when the start of its window is inside the range.
	 *
	 * @param filter the selected series and range
	 */
	public void deletePoints(MetricDataFilter filter) {
		for (String table : RAW_TABLES) {
			mutations.run("ALTER TABLE " + table + " DELETE WHERE " + filter.rawCondition(), filter.parameters());
		}
		for (String table : ROLLUP_TABLES) {
			mutations.run("ALTER TABLE " + table + " DELETE WHERE " + filter.rollupCondition(), filter.parameters());
		}
	}

	private static List<String> tables(boolean withSeries) {
		List<String> tables = new ArrayList<>();
		if (withSeries) {
			tables.add("metric_series");
		}
		tables.addAll(RAW_TABLES);
		tables.addAll(ROLLUP_TABLES);
		return tables;
	}
}
