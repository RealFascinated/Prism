package cc.fascinated.prism.analytics.clickhouse.maintenance;

import cc.fascinated.prism.analytics.ingest.service.KnownSeriesCache;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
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

	private final Client client;
	private final ClickHouseMutations mutations;
	private final KnownSeriesCache knownSeries;

	public MetricDataMaintenance(Client client, ClickHouseMutations mutations, KnownSeriesCache knownSeries) {
		this.client = client;
		this.mutations = mutations;
		this.knownSeries = knownSeries;
	}

	/**
	 * Returns the tables that hold metric points: the raw tables and every rollup.
	 *
	 * @return the table names
	 */
	public static List<String> pointTables() {
		List<String> tables = new ArrayList<>(RAW_TABLES);
		tables.addAll(ROLLUP_TABLES);
		return tables;
	}

	/**
	 * Deletes the points of the series whose label has a value, from one point table. The series are matched exactly by
	 * metric and fingerprint, so a point of another series that shares a fingerprint is kept. Safe to repeat.
	 *
	 * @param projectId the project
	 * @param labelKey the label that selects the series
	 * @param labelValue the label value every selected series has
	 * @param table one of {@link #pointTables()}
	 */
	public void deleteSeriesPoints(UUID projectId, String labelKey, String labelValue, String table) {
		mutations.run("ALTER TABLE " + table + " DELETE WHERE project_id = {projectId:UUID} "
			+ "AND (metric, fingerprint) IN " + seriesSubquery(),
			seriesParameters(projectId, labelKey, labelValue));
	}

	/**
	 * Counts the points that the series whose label has a value still have, across every point table.
	 *
	 * @param projectId the project
	 * @param labelKey the label that selects the series
	 * @param labelValue the label value every selected series has
	 * @return the number of remaining points
	 */
	public long countSeriesPoints(UUID projectId, String labelKey, String labelValue) {
		long total = 0;
		for (String table : pointTables()) {
			total += countRows("SELECT count() AS total FROM " + table + " WHERE project_id = {projectId:UUID} "
				+ "AND (metric, fingerprint) IN " + seriesSubquery(), seriesParameters(projectId, labelKey, labelValue));
		}
		return total;
	}

	/**
	 * Deletes the series whose label has a value, and makes ingest forget every series of the project. Run it after
	 * their points are gone: a series row is what maps a fingerprint to its labels.
	 *
	 * @param projectId the project
	 * @param labelKey the label that selects the series
	 * @param labelValue the label value every selected series has
	 */
	public void deleteSeries(UUID projectId, String labelKey, String labelValue) {
		mutations.run("ALTER TABLE metric_series DELETE WHERE project_id = {projectId:UUID} "
			+ "AND labels[{labelKey:String}] = {labelValue:String}", seriesParameters(projectId, labelKey, labelValue));
		knownSeries.forgetProject(projectId);
	}

	/**
	 * Counts the series whose label has a value.
	 *
	 * @param projectId the project
	 * @param labelKey the label that selects the series
	 * @param labelValue the label value every selected series has
	 * @return the number of remaining series
	 */
	public long countSeries(UUID projectId, String labelKey, String labelValue) {
		return countRows("SELECT count() AS total FROM metric_series WHERE project_id = {projectId:UUID} "
			+ "AND labels[{labelKey:String}] = {labelValue:String}", seriesParameters(projectId, labelKey, labelValue));
	}

	private static String seriesSubquery() {
		return "(SELECT metric, fingerprint FROM metric_series WHERE project_id = {projectId:UUID} "
			+ "AND labels[{labelKey:String}] = {labelValue:String})";
	}

	private static Map<String, Object> seriesParameters(UUID projectId, String labelKey, String labelValue) {
		return Map.of("projectId", projectId.toString(), "labelKey", labelKey, "labelValue", labelValue);
	}

	private long countRows(String statement, Map<String, Object> parameters) {
		return client.queryAll(statement, parameters).getFirst().getLong("total");
	}

	/**
	 * Deletes metrics completely: their series, points and rollups, and makes ingest forget their series
	 * even when a delete fails partway.
	 *
	 * @param projectId the project
	 * @param metrics the metric names to delete
	 */
	public void deleteMetrics(UUID projectId, List<String> metrics) {
		Map<String, Object> parameters = Map.of("projectId", projectId.toString(), "metrics", metrics);
		try {
			for (String table : tables(true)) {
				mutations.run("ALTER TABLE " + table
					+ " DELETE WHERE project_id = {projectId:UUID} AND metric IN {metrics:Array(String)}", parameters);
			}
		} finally {
			knownSeries.forgetMetrics(projectId, metrics);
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
