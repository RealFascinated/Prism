package cc.fascinated.prism.analytics.query.compiler.metric;

import cc.fascinated.prism.analytics.query.compiler.shared.model.Aggregation;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryColumns;
import java.util.ArrayList;
import java.util.List;

/**
 * Wraps a time series query so each series comes back as one row: the bucket starts and the values of the series as
 * two aligned arrays. A grouped query ranks its groups, cuts them to the group limit and returns the total number of
 * groups on every row, so the caller can tell series were left out. The inner query returns one row per bucket and
 * group, in any order: the caller places each value by its bucket.
 *
 * <p>A null metric is {@code nan} for a single metric and, with several, what the metric's aggregation reads for an
 * empty bucket: 0 when it is zero-filled and {@code nan} otherwise. So the arrays hold plain numbers that the client
 * decodes without a wrapper per point.
 */
public final class SeriesRanking {

	private static final String RANK_COLUMN = "rank_value";
	private static final String POINTS_COLUMN = "points";

	/**
	 * Collects the series of a query with one metric.
	 *
	 * @param seriesSql    the query with columns {@code bucket}, the group aliases and {@code metric}
	 * @param groupAliases the group columns in output order; empty for a single series
	 * @param additive     whether a group's rank is the sum of its buckets; otherwise it is the highest bucket
	 * @param maxGroups    most groups to keep
	 * @return the wrapped SQL, with columns {@code buckets}, {@code metric}, the group aliases and, when grouped,
	 *         {@code total_groups}
	 */
	public static String wrap(String seriesSql, List<String> groupAliases, boolean additive, int maxGroups) {
		return collect(seriesSql, groupAliases, List.of(QueryColumns.METRIC), null, additive, maxGroups);
	}

	/**
	 * Collects the series of a query with several metrics, like {@link #wrap}. Groups are ranked by the first metric.
	 *
	 * @param seriesSql    the query with columns {@code bucket}, the group aliases and {@code m0}, {@code m1}, ...
	 * @param groupAliases the group columns in output order; empty for a single series
	 * @param aggregations the aggregation of each {@code m} column
	 * @param additive     whether a group's rank is the sum of the first metric's buckets; otherwise the highest bucket
	 * @param maxGroups    most groups to keep
	 * @return the wrapped SQL, with columns {@code buckets}, {@code m0}, {@code m1}, ..., the group aliases and, when
	 *         grouped, {@code total_groups}
	 */
	public static String wrapMetrics(String seriesSql, List<String> groupAliases,
		List<Aggregation> aggregations, boolean additive, int maxGroups) {
		List<String> metricColumns = new ArrayList<>(aggregations.size());
		for (int index = 0; index < aggregations.size(); index++) {
			metricColumns.add(QueryColumns.metricAlias(index));
		}
		return collect(seriesSql, groupAliases, metricColumns, aggregations, additive, maxGroups);
	}

	private static String collect(String seriesSql, List<String> groupAliases, List<String> metricColumns,
		List<Aggregation> aggregations, boolean additive, int maxGroups) {
		List<String> pointFields = new ArrayList<>();
		pointFields.add("assumeNotNull(toInt64(" + QueryColumns.BUCKET + "))");
		List<String> outputs = new ArrayList<>();
		outputs.add(POINTS_COLUMN + ".1 AS " + QueryColumns.BUCKETS);
		for (int index = 0; index < metricColumns.size(); index++) {
			pointFields.add("ifNull(toFloat64(" + metricColumns.get(index) + "), "
				+ (aggregations != null && aggregations.get(index).zeroFilled() ? "0" : "nan") + ")");
			outputs.add(POINTS_COLUMN + "." + (index + 2) + " AS " + metricColumns.get(index));
		}
		String points = "groupArray((" + String.join(", ", pointFields) + ")) AS " + POINTS_COLUMN;
		if (groupAliases.isEmpty()) {
			return "SELECT " + String.join(", ", outputs) + "\nFROM (\nSELECT " + points + "\nFROM (\n" + seriesSql + "\n)\n)";
		}
		String aliasList = String.join(", ", groupAliases);
		String rank = (additive ? "sum(" : "max(") + metricColumns.getFirst() + ")";
		return "SELECT " + aliasList + ", " + String.join(", ", outputs) + ", " + QueryColumns.TOTAL_GROUPS + "\nFROM (\n"
			+ "SELECT " + aliasList + ", " + rank + " AS " + RANK_COLUMN + ", " + points + ", toInt64(count() OVER ()) AS "
			+ QueryColumns.TOTAL_GROUPS + "\nFROM (\n" + seriesSql + "\n)\nGROUP BY " + aliasList + "\nORDER BY "
			+ RANK_COLUMN + " DESC NULLS LAST, " + aliasList + "\nLIMIT " + maxGroups + "\n)\nORDER BY " + aliasList;
	}
}
