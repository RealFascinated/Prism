package cc.fascinated.prism.analytics.query.compiler.shared;

/**
 * Column aliases the SQL compilers emit and the query service reads back. The shape of a result row is the contract
 * between the two, so both name the columns through here.
 */
public final class QueryColumns {

	public static final String BUCKET = "bucket";
	public static final String METRIC = "metric";
	public static final String BUCKETS = "buckets";
	public static final String VALUE_BUCKET = "value_bucket";
	public static final String FIRST_INDEX = "first_index";
	public static final String INDEX_WIDTH = "index_width";
	public static final String RANGE_START = "range_start";
	public static final String RANGE_WIDTH = "range_width";
	public static final String TOTAL_GROUPS = "total_groups";
	public static final String TOTAL_ROWS = "total_rows";
	public static final String SUGGESTION = "suggestion";
	public static final String OCCURRENCES = "occurrences";

	/**
	 * Builds the expression that floors a timestamp to its bucket: {@code intDiv(ts, seconds) * seconds}.
	 *
	 * @param unixTimestampExpression an expression yielding unix seconds, such as {@code toUnixTimestamp(timestamp)}
	 * @param bucketSeconds           the bucket width in seconds
	 * @return the bucketed timestamp expression
	 */
	public static String bucketExpression(String unixTimestampExpression, long bucketSeconds) {
		return "intDiv(" + unixTimestampExpression + ", " + bucketSeconds + ") * " + bucketSeconds;
	}

	/**
	 * Names the alias of a group column.
	 *
	 * @param index the position of the field in {@code group_by}
	 * @return the alias, such as {@code group0}
	 */
	public static String groupAlias(int index) {
		return "group" + index;
	}

	/**
	 * Names the alias of a metric column that holds the previous period of a table metric.
	 *
	 * @param index the position of the metric in the request
	 * @return the alias, such as {@code p0}
	 */
	public static String previousAlias(int index) {
		return "p" + index;
	}

	/**
	 * Names the alias of a metric column in a multi-metric query or a table.
	 *
	 * @param index the position of the metric in the request
	 * @return the alias, such as {@code m0}
	 */
	public static String metricAlias(int index) {
		return "m" + index;
	}
}
