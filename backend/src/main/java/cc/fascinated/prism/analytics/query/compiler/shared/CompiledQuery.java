package cc.fascinated.prism.analytics.query.compiler.shared;

import java.util.List;
import java.util.Map;

import cc.fascinated.prism.analytics.query.compiler.shared.model.Aggregation;
import cc.fascinated.prism.analytics.query.compiler.shared.model.QueryInterval;
import cc.fascinated.prism.analytics.query.compiler.shared.model.QuerySource;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindow;

/**
 * A query ready to run, plus what is needed to turn its rows into a response.
 *
 * @param sql          parameterised SQL, ClickHouse for the events source and Postgres for usage; every request value is in {@code parameters}
 * @param parameters   query parameters by name
 * @param fromMillis   start of the first bucket, epoch milliseconds; the exact start of the range for a table query
 * @param toMillis     end of the last bucket (exclusive), epoch milliseconds; the exact end of the range for a table query
 * @param interval     the resolved bucket width, never {@link QueryInterval#AUTO}; {@code null} for a table query
 * @param aggregation  the aggregation, which decides how empty buckets read; {@code null} for a table query or a multi-metric time series
 * @param groupBy      the group-by fields in output order; each row carries them as {@code group0}, {@code group1}, ...
 * @param fromRollup   whether the SQL reads {@code events_hourly}
 * @param serverSettings extra ClickHouse settings this query must run under, such as the cap on inner groups
 * @param metricKeys   the metric keys of a table query or multi-metric time series in output order, each row carrying them as {@code m0}, {@code m1}, ...; empty for a single-metric time series query
 * @param metricAggregations the aggregation of each metric key, in the same order, which decides how its empty buckets read
 * @param limit        most rows of a table query
 * @param source       which database the SQL runs on
 * @param distribution whether the query is a distribution over time: rows of time bucket, value column and count
 * @param previous     the period before {@code fromMillis} that the statement also answers, or {@code null}; for a time series
 *                     the statement reads the buckets of both periods, for a table it has a column per metric for each
 */
public record CompiledQuery(String sql, Map<String, Object> parameters, long fromMillis, long toMillis,
	QueryInterval interval, Aggregation aggregation, List<String> groupBy, boolean fromRollup,
	Map<String, String> serverSettings, List<String> metricKeys, List<Aggregation> metricAggregations, int limit, QuerySource source,
	boolean distribution, QueryWindow previous) {

	/** @return the start in whole epoch seconds, rounded down, which is what bucket arithmetic steps from */
	public long fromEpoch() {
		return Math.floorDiv(fromMillis, 1000L);
	}

	/**
	 * @return the end in whole epoch seconds, rounded up so a sub-second end still covers its last second
	 */
	public long toEpoch() {
		return Math.ceilDiv(toMillis, 1000L);
	}

	/** Whether the query is a table query, which answers with one row per group and no buckets. */
	public boolean table() {
		return !metricKeys.isEmpty() && interval == null;
	}

	/** Whether the query is a time series of several named metrics, each row carrying a bucket and every metric. */
	public boolean multiSeries() {
		return !metricKeys.isEmpty() && interval != null;
	}
}
