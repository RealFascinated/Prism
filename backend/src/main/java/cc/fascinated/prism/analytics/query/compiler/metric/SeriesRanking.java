package cc.fascinated.prism.analytics.query.compiler.metric;

import cc.fascinated.prism.analytics.query.compiler.shared.QueryColumns;
import java.util.ArrayList;
import java.util.List;

/**
 * Wraps a grouped time series query so it keeps only the groups that matter. The inner query returns one row per
 * bucket and group; the wrapper ranks the groups, cuts them to the group limit and returns the surviving buckets with
 * the total number of groups on every row, so the caller can tell series were left out.
 */
public final class SeriesRanking {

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
	public static String wrap(String seriesSql, List<String> groupAliases, boolean additive, int maxGroups) {
		String aliasList = String.join(", ", groupAliases);
		String rank = (additive ? "sum(" : "max(") + QueryColumns.METRIC + ")";
		return "SELECT " + aliasList + ", point.1 AS " + QueryColumns.BUCKET + ", point.2 AS " + QueryColumns.METRIC + ", "
			+ QueryColumns.TOTAL_GROUPS + "\nFROM (\n"
			+ "SELECT " + aliasList + ", " + rank + " AS " + RANK_COLUMN + ", groupArray((" + QueryColumns.BUCKET + ", "
			+ QueryColumns.METRIC + ")) AS " + POINTS_COLUMN + ", toInt64(count() OVER ()) AS " + QueryColumns.TOTAL_GROUPS + "\nFROM (\n"
			+ seriesSql + "\n)\nGROUP BY " + aliasList + "\nORDER BY " + RANK_COLUMN + " DESC NULLS LAST, " + aliasList
			+ "\nLIMIT " + maxGroups + "\n)\nARRAY JOIN " + POINTS_COLUMN + " AS point\nORDER BY " + aliasList + ", "
			+ QueryColumns.BUCKET;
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
	public static String wrapMetrics(String seriesSql, List<String> groupAliases, int metricCount, boolean additive,
		int maxGroups) {
		String aliasList = String.join(", ", groupAliases);
		String rank = (additive ? "sum(" : "max(") + QueryColumns.metricAlias(0) + ")";
		List<String> pointFields = new ArrayList<>();
		List<String> outputs = new ArrayList<>();
		pointFields.add(QueryColumns.BUCKET);
		outputs.add("point.1 AS " + QueryColumns.BUCKET);
		for (int index = 0; index < metricCount; index++) {
			pointFields.add(QueryColumns.metricAlias(index));
			outputs.add("point." + (index + 2) + " AS " + QueryColumns.metricAlias(index));
		}
		return "SELECT " + aliasList + ", " + String.join(", ", outputs) + ", " + QueryColumns.TOTAL_GROUPS + "\nFROM (\n"
			+ "SELECT " + aliasList + ", " + rank + " AS " + RANK_COLUMN + ", groupArray((" + String.join(", ", pointFields)
			+ ")) AS " + POINTS_COLUMN + ", toInt64(count() OVER ()) AS " + QueryColumns.TOTAL_GROUPS + "\nFROM (\n" + seriesSql
			+ "\n)\nGROUP BY " + aliasList + "\nORDER BY " + RANK_COLUMN + " DESC NULLS LAST, " + aliasList + "\nLIMIT "
			+ maxGroups + "\n)\nARRAY JOIN " + POINTS_COLUMN + " AS point\nORDER BY " + aliasList + ", " + QueryColumns.BUCKET;
	}
}
