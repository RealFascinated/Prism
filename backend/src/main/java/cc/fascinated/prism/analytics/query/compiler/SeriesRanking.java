package cc.fascinated.prism.analytics.query.compiler;

import java.util.ArrayList;
import java.util.List;

/**
 * Wraps a grouped time series query so it keeps only the groups that matter. The inner query returns one row per
 * bucket and group; the wrapper ranks the groups, cuts them to the group limit and returns the surviving buckets with
 * the total number of groups on every row, so the caller can tell series were left out.
 */
final class SeriesRanking {

	static final String BUCKET_COLUMN = "bucket";
	static final String METRIC_COLUMN = "metric";
	static final String TOTAL_GROUPS_COLUMN = "total_groups";

	private static final String RANK_COLUMN = "rank_value";
	private static final String POINTS_COLUMN = "points";

	/**
	 * Ranks and cuts the groups of a series query.
	 *
	 * @param seriesSql    the query with columns {@code bucket}, the group aliases and {@code metric}
	 * @param groupAliases the group columns in output order
	 * @param additive     whether a group's rank is the sum of its buckets; otherwise it is the highest bucket
	 * @param maxGroups    most groups to keep
	 * @return the wrapped SQL
	 */
	static String wrap(String seriesSql, List<String> groupAliases, boolean additive, int maxGroups) {
		String aliasList = String.join(", ", groupAliases);
		String rank = (additive ? "sum(" : "max(") + METRIC_COLUMN + ")";
		return "SELECT " + aliasList + ", point.1 AS " + BUCKET_COLUMN + ", point.2 AS " + METRIC_COLUMN + ", "
			+ TOTAL_GROUPS_COLUMN + "\nFROM (\n"
			+ "SELECT " + aliasList + ", " + rank + " AS " + RANK_COLUMN + ", groupArray((" + BUCKET_COLUMN + ", "
			+ METRIC_COLUMN + ")) AS " + POINTS_COLUMN + ", count() OVER () AS " + TOTAL_GROUPS_COLUMN + "\nFROM (\n"
			+ seriesSql + "\n)\nGROUP BY " + aliasList + "\nORDER BY " + RANK_COLUMN + " DESC NULLS LAST, " + aliasList
			+ "\nLIMIT " + maxGroups + "\n)\nARRAY JOIN " + POINTS_COLUMN + " AS point\nORDER BY " + aliasList + ", "
			+ BUCKET_COLUMN;
	}

	/**
	 * Ranks and cuts the groups of a multi-metric series query, like {@link #wrap} but keeping every metric column.
	 * Groups are ranked by the first metric.
	 *
	 * @param seriesSql    the query with columns {@code bucket}, the group aliases and {@code m0}, {@code m1}, ...
	 * @param groupAliases the group columns in output order
	 * @param metricCount  how many {@code m} columns the query has
	 * @param additive     whether a group's rank is the sum of the first metric's buckets; otherwise the highest bucket
	 * @param maxGroups    most groups to keep
	 * @return the wrapped SQL
	 */
	static String wrapMetrics(String seriesSql, List<String> groupAliases, int metricCount, boolean additive,
		int maxGroups) {
		String aliasList = String.join(", ", groupAliases);
		String rank = (additive ? "sum(" : "max(") + "m0)";
		List<String> pointFields = new ArrayList<>();
		List<String> outputs = new ArrayList<>();
		pointFields.add(BUCKET_COLUMN);
		outputs.add("point.1 AS " + BUCKET_COLUMN);
		for (int index = 0; index < metricCount; index++) {
			pointFields.add("m" + index);
			outputs.add("point." + (index + 2) + " AS m" + index);
		}
		return "SELECT " + aliasList + ", " + String.join(", ", outputs) + ", " + TOTAL_GROUPS_COLUMN + "\nFROM (\n"
			+ "SELECT " + aliasList + ", " + rank + " AS " + RANK_COLUMN + ", groupArray((" + String.join(", ", pointFields)
			+ ")) AS " + POINTS_COLUMN + ", count() OVER () AS " + TOTAL_GROUPS_COLUMN + "\nFROM (\n" + seriesSql
			+ "\n)\nGROUP BY " + aliasList + "\nORDER BY " + RANK_COLUMN + " DESC NULLS LAST, " + aliasList + "\nLIMIT "
			+ maxGroups + "\n)\nARRAY JOIN " + POINTS_COLUMN + " AS point\nORDER BY " + aliasList + ", " + BUCKET_COLUMN;
	}
}
