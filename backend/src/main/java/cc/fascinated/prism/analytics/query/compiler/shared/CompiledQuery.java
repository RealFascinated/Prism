package cc.fascinated.prism.analytics.query.compiler.shared;

import java.util.List;
import java.util.Map;

/**
 * A query ready to run, plus what is needed to turn its rows into a response.
 *
 * @param sql          parameterised SQL, ClickHouse for the events source and Postgres for usage; every request value is in {@code parameters}
 * @param parameters   query parameters by name
 * @param fromEpoch    start of the first bucket, epoch seconds; the start of the range for a table query
 * @param toEpoch      end of the last bucket (exclusive), epoch seconds; the end of the range for a table query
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
 */
public record CompiledQuery(String sql, Map<String, Object> parameters, long fromEpoch, long toEpoch,
	QueryInterval interval, Aggregation aggregation, List<String> groupBy, boolean fromRollup,
	Map<String, String> serverSettings, List<String> metricKeys, List<Aggregation> metricAggregations, int limit, QuerySource source,
	boolean distribution) {

	/** Whether the query is a table query, which answers with one row per group and no buckets. */
	public boolean table() {
		return !metricKeys.isEmpty() && interval == null;
	}

	/** Whether the query is a time series of several named metrics, each row carrying a bucket and every metric. */
	public boolean multiSeries() {
		return !metricKeys.isEmpty() && interval != null;
	}
}
