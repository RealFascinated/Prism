package cc.fascinated.prism.analytics.query.compiler.metric;

import static cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors.invalid;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.validation.MetricBuckets;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.query.compiler.shared.Aggregation;
import cc.fascinated.prism.analytics.query.compiler.shared.CompiledQuery;
import cc.fascinated.prism.analytics.query.compiler.shared.FilterSql;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryColumns;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryInterval;
import cc.fascinated.prism.analytics.query.compiler.shared.QuerySource;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryWindow;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryWindows;
import cc.fascinated.prism.analytics.query.compiler.shared.RatePer;
import cc.fascinated.prism.analytics.query.compiler.shared.TableColumns;
import cc.fascinated.prism.analytics.query.compiler.shared.WireNamed;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryFilter;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.validation.MetricNames;
import cc.fascinated.prism.common.validation.PropertyKeys;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Compiles {@code source: metrics} queries to ClickHouse SQL. Like {@link QueryCompiler} it never puts a request value
 * into the text: the metric name, label keys and label values are all query parameters, and the project id comes from
 * the access check.
 *
 * <p>A query reads the raw {@code metric_samples} and {@code metric_buckets} tables for buckets narrower than 5
 * minutes, and the 5 minute, hourly or daily rollups for wider ones; every table holds the same data, so the numbers
 * agree. Labels live in {@code metric_series}, not in the sample tables: a filter becomes a fingerprint subquery and a
 * {@code group_by} joins the samples to the series on the fingerprint. Percentiles merge the histogram buckets of all
 * matching series and read the quantile from the merged counts, so they stay correct when series are combined, which
 * averaging per-series percentiles would not.
 */
@Component
public class MetricQueryCompiler {

	/** The aggregations a metric query accepts; which of them a metric allows depends on its kind. */
	private static final List<Aggregation> METRIC_AGGREGATIONS = List.of(Aggregation.SUM, Aggregation.RATE,
		Aggregation.AVG, Aggregation.MIN, Aggregation.MAX, Aggregation.LATEST, Aggregation.P50, Aggregation.P90,
		Aggregation.P95, Aggregation.P99);
	private static final Map<MetricKind, Set<Aggregation>> KIND_AGGREGATIONS = Map.of(
		MetricKind.COUNTER, EnumSet.of(Aggregation.SUM, Aggregation.RATE, Aggregation.AVG, Aggregation.MIN,
			Aggregation.MAX, Aggregation.LATEST),
		MetricKind.GAUGE, EnumSet.of(Aggregation.LATEST, Aggregation.AVG, Aggregation.MIN, Aggregation.MAX),
		MetricKind.HISTOGRAM, EnumSet.of(Aggregation.SUM, Aggregation.RATE, Aggregation.AVG, Aggregation.MIN,
			Aggregation.MAX, Aggregation.P50, Aggregation.P90, Aggregation.P95, Aggregation.P99));
	private static final long MILLIS_PER_SECOND = 1000L;
	private static final long FIVE_MINUTES_SECONDS = QueryInterval.FIVE_MINUTES.seconds();
	private static final long ONE_HOUR_SECONDS = QueryInterval.ONE_HOUR.seconds();
	private static final long ONE_DAY_SECONDS = QueryInterval.ONE_DAY.seconds();
	private static final long MAX_SPREAD_BUCKETS = 60;
	private static final String VALUE_COLUMN = "bucket_value";
	private static final String WEIGHT_COLUMN = "bucket_weight";
	private static final String SERIES_SCOPE = "project_id = {projectId:UUID} AND metric = {metric:String}";
	private static final String BUCKET_VALUE = "2 * pow(" + MetricBuckets.GAMMA + ", idx) / (" + MetricBuckets.GAMMA
		+ " + 1)";

	private final QueryProperties queryProperties;
	private final IngestProperties ingestProperties;
	private final QueryWindows windows;
	private final FilterSql filterSql;
	private final TableColumns tableColumns;

	public MetricQueryCompiler(QueryProperties queryProperties, IngestProperties ingestProperties, QueryWindows windows,
		FilterSql filterSql, TableColumns tableColumns) {
		this.queryProperties = queryProperties;
		this.ingestProperties = ingestProperties;
		this.windows = windows;
		this.filterSql = filterSql;
		this.tableColumns = tableColumns;
	}

	/**
	 * Validates a metrics query and compiles it.
	 *
	 * @param projectId the project from the access check
	 * @param request   the query, whose source is {@code metrics}
	 * @param kind      the kind of the metric from {@code metric_series}, or {@code null} when not known, which skips
	 *                  the check of the aggregation against the kind
	 * @return the SQL, its parameters and the shape of its result
	 * @throws ApiException 400 {@code invalid_query} for a bad query, 400
	 *                      {@code aggregation_not_supported_for_kind} when the metric's kind cannot be reduced that way
	 */
	public CompiledQuery compile(UUID projectId, QueryRequest request, MetricKind kind) {
		rejectUnsupported(request);
		String metric = requireMetric(request.metric());
		List<QueryFilter> filters = request.filters() == null ? List.of() : request.filters();
		if (filters.size() > queryProperties.maxFilters()) {
			throw invalid("filters can have at most " + queryProperties.maxFilters() + " entries");
		}
		List<String> groupBy = request.groupBy() == null ? List.of() : request.groupBy();
		if (groupBy.size() > queryProperties.maxGroupBy()) {
			throw invalid("group_by can have at most " + queryProperties.maxGroupBy() + " fields");
		}
		if (new HashSet<>(groupBy).size() != groupBy.size()) {
			throw invalid("group_by has a repeated field");
		}
		groupBy.forEach((key) -> requireLabelKey(key, "group_by"));

		boolean comparing = Boolean.TRUE.equals(request.previousPeriod());
		boolean difference = Boolean.TRUE.equals(request.difference());
		if (difference) {
			if (request.valueBuckets() != null) {
				throw invalid("difference cannot be used with value_buckets");
			}
			if (comparing) {
				throw invalid("difference cannot be used with previous_period");
			}
			if (request.metrics() != null) {
				throw invalid("difference cannot be used with metrics");
			}
		}
		if (request.valueBuckets() != null) {
			if (comparing) {
				throw invalid("previous_period cannot be used with value_buckets");
			}
			return compileDistribution(projectId, request, metric, kind, filters, groupBy);
		}
		boolean series = TableColumns.isSeries(request);
		boolean table = request.metrics() != null && !series;
		if (comparing && (table || !groupBy.isEmpty())) {
			throw invalid(table ? "previous_period cannot be used with a metrics table"
				: "previous_period cannot be used with group_by");
		}
		TableColumns.TablePlan plan = null;
		List<TableColumns.Column> columns = List.of();
		Aggregation aggregation = null;
		RatePer ratePer = null;
		if (table || series) {
			TableColumns.PropertyRule propertyRule = (columnAggregation, property, fieldName) -> {
				if (property != null) {
					throw invalid(fieldName + " cannot be used with source metrics");
				}
			};
			if (series) {
				columns = tableColumns.parseSeries(request, groupBy, propertyRule);
			} else {
				plan = tableColumns.parse(request, groupBy, propertyRule);
				columns = plan.columns();
			}
			for (int index = 0; index < columns.size(); index++) {
				requireSupported(columns.get(index).aggregation(), metric, kind, "metrics[" + index + "].aggregation");
			}
		} else {
			if (request.orderBy() != null || request.limit() != null) {
				throw invalid("order_by and limit need metrics");
			}
			if (request.aggregation() == null) {
				throw invalid("aggregation or metrics is required");
			}
			aggregation = WireNamed.parse(Aggregation.class, request.aggregation(), "aggregation");
			requireSupported(aggregation, metric, kind, "aggregation");
			ratePer = RatePer.require(aggregation, request.per(), "per");
		}
		QueryWindow window = windows.resolve(request, table);
		Rollup rollup = table ? tableSource(window) : rollupFor(window.interval().seconds());

		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("metric", metric);
		long readFromMillis = window.readFromMillis();
		if (difference) {
			long stepMillis = window.interval().seconds() * MILLIS_PER_SECOND;
			readFromMillis -= stepMillis;
			parameters.put("differenceFrom", window.fromEpoch());
		}
		parameters.put("from", readFromMillis);
		parameters.put("to", window.readToMillis());
		Scope scope = new Scope(parameters, groupBy);
		for (int index = 0; index < filters.size(); index++) {
			scope.conditions.add(filterSql.compile(filters.get(index), "filter" + index, parameters,
				(field) -> scope.label(requireLabelKey(field, "filters[].property")),
				(field) -> "accurateCastOrNull(" + scope.label(requireLabelKey(field, "filters[].property"))
					+ ", 'Float64')"));
		}
		Map<String, String> serverSettings = Map.of("prefer_column_name_to_alias", "1", "join_use_nulls", "1",
			"use_statistics", "0"); // Estimating selectivity costs more than it saves on these fixed-shape charts.
		if (table) {
			return compileTable(request, groupBy, plan, kind, scope, rollup, window, serverSettings);
		}
		if (series) {
			return compileMultiSeries(groupBy, columns, kind, scope, rollup, window, serverSettings);
		}
		String sql = seriesSql(aggregation, ratePer, kind, scope, rollup, window, difference);
		return new CompiledQuery(sql, parameters, window.fromMillis(), window.toMillis(), window.interval(), aggregation,
			groupBy, rollup.rolledUp(), serverSettings, List.of(), List.of(), 0, QuerySource.METRICS, false, window.previous());
	}

	/**
	 * Compiles a distribution over time: how many observations of a histogram fell in each column of its value range,
	 * for each time bucket. The stored log buckets of the range are summed per time bucket first. The value range then
	 * runs from the lowest to the highest stored bucket, split into at most {@code value_buckets} columns of equal width
	 * in log buckets, so the columns are even on a logarithmic axis. Observations that were not above zero have no log
	 * bucket; they are counted in the lowest column, so the cells add up to the observations of the range.
	 */
	private CompiledQuery compileDistribution(UUID projectId, QueryRequest request, String metric, MetricKind kind,
		List<QueryFilter> filters, List<String> groupBy) {
		if (request.aggregation() != null || request.metrics() != null || request.per() != null
			|| request.orderBy() != null || request.limit() != null || !groupBy.isEmpty()) {
			throw invalid("value_buckets cannot be used with aggregation, metrics, per, order_by, limit or group_by");
		}
		int valueBuckets = request.valueBuckets();
		if (valueBuckets < 2 || valueBuckets > queryProperties.maxValueBuckets()) {
			throw invalid("value_buckets must be between 2 and " + queryProperties.maxValueBuckets());
		}
		if (kind != null && kind != MetricKind.HISTOGRAM) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "aggregation_not_supported_for_kind",
				"value_buckets cannot be used with the " + kind.wireName() + " metric " + metric
					+ "; it needs a histogram");
		}
		QueryWindow window = windows.resolve(request, false);
		Rollup rollup = rollupFor(window.interval().seconds());
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("metric", metric);
		parameters.put("from", window.fromMillis());
		parameters.put("to", window.toMillis());
		parameters.put("valueBuckets", valueBuckets);
		Scope scope = new Scope(parameters, groupBy);
		for (int index = 0; index < filters.size(); index++) {
			scope.conditions.add(filterSql.compile(filters.get(index), "filter" + index, parameters,
				(field) -> scope.label(requireLabelKey(field, "filters[].property")),
				(field) -> "accurateCastOrNull(" + scope.label(requireLabelKey(field, "filters[].property"))
					+ ", 'Float64')"));
		}
		String bucket = QueryColumns.bucketExpression("toUnixTimestamp(" + rollup.timeColumn() + ")",
			window.interval().seconds());
		String sums = "SELECT " + bucket + " AS " + QueryColumns.BUCKET + ", idx, sum(" + rollup.bucketCount() + ") AS "
			+ WEIGHT_COLUMN + "\n" + scope.from(rollup.buckets(), rollup, List.of()) + "\nGROUP BY "
			+ QueryColumns.BUCKET + ", idx\nUNION ALL\nSELECT " + bucket + " AS " + QueryColumns.BUCKET
			+ ", CAST(NULL AS Nullable(Int32)) AS idx, sum(" + rollup.zeroCount() + ") AS " + WEIGHT_COLUMN + "\n"
			+ scope.from(rollup.samples(), rollup, List.of(rollup.zeroCount() + " > 0")) + "\nGROUP BY "
			+ QueryColumns.BUCKET;
		String ranged = "SELECT " + QueryColumns.BUCKET + ", idx, " + WEIGHT_COLUMN + ", min(idx) OVER () AS "
			+ QueryColumns.FIRST_INDEX + ", intDiv(max(idx) OVER () - min(idx) OVER (), {valueBuckets:UInt32}) + 1 AS "
			+ QueryColumns.INDEX_WIDTH + "\nFROM (\n" + sums + "\n)";
		String sql = "SELECT " + QueryColumns.BUCKET + ", ifNull(intDiv(idx - " + QueryColumns.FIRST_INDEX + ", "
			+ QueryColumns.INDEX_WIDTH + "), 0) AS " + QueryColumns.VALUE_BUCKET + ", toInt64(sum(" + WEIGHT_COLUMN + ")) AS "
			+ QueryColumns.METRIC + ", any(" + QueryColumns.FIRST_INDEX + ") AS " + QueryColumns.RANGE_START
			+ ", any(" + QueryColumns.INDEX_WIDTH + ") AS " + QueryColumns.RANGE_WIDTH + "\nFROM (\n" + ranged
			+ "\n)\nGROUP BY " + QueryColumns.BUCKET + ", " + QueryColumns.VALUE_BUCKET + "\nORDER BY "
			+ QueryColumns.BUCKET + ", " + QueryColumns.VALUE_BUCKET;
		return new CompiledQuery(sql, parameters, window.fromMillis(), window.toMillis(), window.interval(), null, groupBy,
			rollup.rolledUp(), Map.of("prefer_column_name_to_alias", "1", "join_use_nulls", "1", "use_statistics", "0"),
			List.of(), List.of(), 0, QuerySource.METRICS, true, window.previous());
	}

	private static void rejectUnsupported(QueryRequest request) {
		String unsupported = request.actorKind() != null ? QueryCompiler.ACTOR_KIND_FIELD
			: request.eventName() != null ? "event_name"
			: request.property() != null ? "property"
			: request.inner() != null ? "inner"
			: request.cohort() != null ? "cohort" : null;
		if (unsupported != null) {
			throw invalid(unsupported + " cannot be used with source metrics");
		}
	}

	private String requireMetric(String metric) {
		if (metric == null) {
			throw invalid("metric is required with source metrics");
		}
		if (!MetricNames.isValid(metric, ingestProperties.maxMetricNameLength())) {
			throw invalid("metric must be a metric name from list_metrics: letters, digits, underscores and dots, "
				+ "not starting with a digit, at most " + ingestProperties.maxMetricNameLength() + " characters");
		}
		return metric;
	}

	private String requireLabelKey(String key, String fieldName) {
		if (!PropertyKeys.isValid(key, ingestProperties.maxPropertyKeyLength())) {
			throw invalid(fieldName + " must be a label key: letters, digits and underscores, not starting with a digit, "
				+ "at most " + ingestProperties.maxPropertyKeyLength() + " characters");
		}
		return key;
	}

	/**
	 * Checks an aggregation against the metrics queries accept at all and, when the kind is known, against the kind.
	 */
	private static void requireSupported(Aggregation aggregation, String metric, MetricKind kind, String fieldName) {
		if (!METRIC_AGGREGATIONS.contains(aggregation)) {
			throw invalid(fieldName + " must be one of: "
				+ String.join(", ", METRIC_AGGREGATIONS.stream().map(Aggregation::wireName).toList()));
		}
		if (kind != null && !KIND_AGGREGATIONS.get(kind).contains(aggregation)) {
			List<String> allowed = KIND_AGGREGATIONS.get(kind).stream().map(Aggregation::wireName).sorted().toList();
			throw new ApiException(HttpStatus.BAD_REQUEST, "aggregation_not_supported_for_kind",
				fieldName + " " + aggregation.wireName() + " cannot be used with the " + kind.wireName() + " metric "
					+ metric + "; use one of: " + String.join(", ", allowed));
		}
	}

	/**
	 * Picks the table family for time series buckets of the given width: the widest rollup that every bucket is a
	 * whole number of windows of.
	 */
	private static Rollup rollupFor(long intervalSeconds) {
		if (intervalSeconds >= ONE_DAY_SECONDS) {
			return Rollup.DAILY;
		}
		if (intervalSeconds >= ONE_HOUR_SECONDS) {
			return Rollup.HOURLY;
		}
		return intervalSeconds >= FIVE_MINUTES_SECONDS ? Rollup.FIVE_MINUTES : Rollup.RAW;
	}

	/**
	 * Picks the tables a table query reads. A table query's range is exact, so the widest rollup whose windows the
	 * range starts and ends on is used, because it reads the fewest rows; a range that no rollup aligns to reads the raw
	 * tables, which can honour the exact bounds.
	 */
	private static Rollup tableSource(QueryWindow window) {
		for (Rollup rollup : List.of(Rollup.DAILY, Rollup.HOURLY, Rollup.FIVE_MINUTES)) {
			long rollupMillis = rollup.seconds * MILLIS_PER_SECOND;
			if (window.fromMillis() % rollupMillis == 0 && window.toMillis() % rollupMillis == 0) {
				return rollup;
			}
		}
		return Rollup.RAW;
	}

	/**
	 * Builds the aggregation over the samples of one bucket and group.
	 *
	 * @param table  whether the query is a table query, where an empty result must read as no value for aggregations
	 *               that have no neutral value
	 * @param spread whether the rows come from {@link #spreadSamples}, where the latest value is the one of the point
	 *               that ended last rather than of the bucket start
	 */
	private static String aggregate(Aggregation aggregation, RatePer per, MetricKind kind, Rollup rollup,
		boolean table, boolean spread) {
		String reduced = switch (aggregation) {
			case SUM -> rollup.sumValue();
			case RATE -> per.scale(kind == MetricKind.HISTOGRAM ? rollup.sumObservations() : rollup.sumValue(),
				rollup.coveredSeconds());
			case AVG -> "if(" + rollup.sumObservations() + " = 0, NULL, " + rollup.sumValue() + " / "
				+ rollup.sumObservations() + ")";
			case MIN -> rollup.minValue();
			case MAX -> rollup.maxValue();
			case LATEST -> spread ? "argMax(point_value, point_timestamp)" : rollup.lastValue();
			default -> throw new IllegalStateException("not a sample aggregation: " + aggregation);
		};
		boolean noNeutralValue = aggregation == Aggregation.MIN || aggregation == Aggregation.MAX
			|| aggregation == Aggregation.LATEST;
		return table && noNeutralValue ? "if(count() = 0, NULL, " + reduced + ")" : reduced;
	}

	private static String quantile(Aggregation aggregation) {
		return "quantilesExactWeighted(" + Aggregation.PERCENTILE_LEVELS + ")(" + VALUE_COLUMN + ", " + WEIGHT_COLUMN + ")["
			+ aggregation.percentileRank() + "]";
	}

	/**
	 * Builds a time series query: one row per bucket and group, ranked and cut to the group limit when grouped.
	 */
	private String seriesSql(Aggregation aggregation, RatePer per, MetricKind kind, Scope scope, Rollup rollup,
		QueryWindow window, boolean difference) {
		List<String> groupColumns = scope.groupColumns();
		String bucket = QueryColumns.bucketExpression("toUnixTimestamp(" + rollup.timeColumn() + ")",
			window.interval().seconds());
		List<String> groupByColumns = new ArrayList<>(groupColumns);
		groupByColumns.addFirst(QueryColumns.BUCKET);
		String sql;
		if (aggregation.isPercentile()) {
			sql = "SELECT " + String.join(", ", groupByColumns) + ", " + quantile(aggregation) + " AS " + QueryColumns.METRIC
				+ "\nFROM (\n" + bucketRows(scope, rollup, bucket + " AS " + QueryColumns.BUCKET) + "\n)\nGROUP BY "
				+ String.join(", ", groupByColumns);
		} else {
			boolean spread = spreads(kind, rollup);
			String reduced = aggregate(aggregation, per, kind, rollup, false, spread);
			List<String> select = new ArrayList<>();
			select.add(bucket + " AS " + QueryColumns.BUCKET);
			select.addAll(groupColumns);
			select.add(reduced + " AS " + QueryColumns.METRIC);
			sql = "SELECT " + String.join(", ", select) + "\n"
				+ scope.from(spread ? spreadSamples(window) : rollup.samples(), rollup, List.of())
				+ "\nGROUP BY " + String.join(", ", groupByColumns);
		}
		if (difference) {
			sql = differenceSql(sql, groupColumns, window.interval().seconds());
		}
		return SeriesRanking.wrap(sql, groupColumns, aggregation.summedAcrossBuckets(),
			queryProperties.maxGroups());
	}

	/**
	 * Replaces each bucket's value with its change from the bucket before it in the same series. Incoming rows include
	 * one extra earlier bucket as the baseline; a missing or non-finite baseline, or a gap between the buckets, leaves
	 * the change as NaN so it reads as no value. Rows before the requested range are dropped after the window is read.
	 */
	private static String differenceSql(String seriesSql, List<String> groupColumns, long stepSeconds) {
		String partition = groupColumns.isEmpty() ? ""
			: "PARTITION BY " + String.join(", ", groupColumns) + " ";
		String over = "OVER (" + partition + "ORDER BY " + QueryColumns.BUCKET + ")";
		String bucket = "toInt64(" + QueryColumns.BUCKET + ")";
		String metric = "ifNull(toFloat64(" + QueryColumns.METRIC + "), CAST(nan AS Float64))";
		List<String> selected = new ArrayList<>();
		selected.add(QueryColumns.BUCKET);
		selected.addAll(groupColumns);
		selected.add("if(prev_bucket = " + bucket + " - " + stepSeconds + " AND isFinite(base_metric) AND isFinite(prev_metric), "
			+ "base_metric - prev_metric, CAST(nan AS Float64)) AS " + QueryColumns.METRIC);
		return "SELECT " + String.join(", ", selected) + "\nFROM (\n"
			+ "SELECT " + QueryColumns.BUCKET + (groupColumns.isEmpty() ? "" : ", " + String.join(", ", groupColumns))
			+ ", " + metric + " AS base_metric, lagInFrame(" + bucket + ", 1, toInt64(-1)) " + over
			+ " AS prev_bucket, lagInFrame(base_metric, 1, CAST(nan AS Float64)) " + over + " AS prev_metric\n"
			+ "FROM (\n" + seriesSql + "\n)\n)\nWHERE " + QueryColumns.BUCKET + " >= {differenceFrom:Int64}";
	}

	/**
	 * Whether a series over the raw tables spreads each point over the buckets of its window. Counters and histograms
	 * are stored as one increase per publish window, stamped at the window end, so a bucket narrower than the spacing of
	 * the points would otherwise hold none and read 0. Gauges are readings, not increases, and rollups hold buckets of
	 * at least 5 minutes, which every window ends inside of.
	 */
	private static boolean spreads(MetricKind kind, Rollup rollup) {
		return rollup == Rollup.RAW && (kind == MetricKind.COUNTER || kind == MetricKind.HISTOGRAM);
	}

	/**
	 * Builds the raw samples as one row per point and bucket its window {@code (end - duration, end]} overlaps, stamped
	 * at the bucket start. {@code value}, {@code count} and {@code duration_ms} are cut in proportion to the overlap, so
	 * the buckets of a point add up to the point and a rate of them divides by the seconds the data covers of the
	 * bucket; {@code min} and {@code max} are kept, and {@code point_value} and {@code point_timestamp} are the point
	 * itself for the latest value. A window longer than {@link #MAX_SPREAD_BUCKETS} buckets is spread over its last
	 * ones, which bounds the rows per point; points stamped just after the range are read as their windows reach into
	 * it.
	 */
	private static String spreadSamples(QueryWindow window) {
		long stepMillis = window.interval().seconds() * MILLIS_PER_SECOND;
		long maxSpanMillis = stepMillis * MAX_SPREAD_BUCKETS;
		return "(SELECT project_id, metric, fingerprint,\n"
			+ "fromUnixTimestamp64Milli(spread_bucket * " + stepMillis + ", 'UTC') AS timestamp,\n"
			+ "point_value * spread_fraction AS value, point_count * spread_fraction AS count,\n"
			+ "point_duration * spread_fraction AS duration_ms, min, max, point_value, point_timestamp\n"
			+ "FROM (SELECT project_id, metric, fingerprint, point_value, point_count, point_duration, min, max,\n"
			+ "point_timestamp, end_millis, span_millis, spread_bucket,\n"
			+ "if(span_millis = 0, 1, (least(end_millis, (spread_bucket + 1) * " + stepMillis
			+ ") - greatest(end_millis - span_millis, spread_bucket * " + stepMillis + ")) / span_millis) AS spread_fraction\n"
			+ "FROM (SELECT project_id, metric, fingerprint, timestamp AS point_timestamp, value AS point_value,\n"
			+ "count AS point_count, duration_ms AS point_duration, min, max,\n"
			+ "toUnixTimestamp64Milli(timestamp) AS end_millis, least(toInt64(duration_ms), " + maxSpanMillis
			+ ") AS span_millis\n"
			+ "FROM metric_samples\nWHERE " + SERIES_SCOPE + " AND timestamp >= fromUnixTimestamp64Milli({from:Int64})"
			+ " AND timestamp < fromUnixTimestamp64Milli({to:Int64} + " + maxSpanMillis + "))\n"
			+ "ARRAY JOIN range(toUInt64(intDiv(end_millis - span_millis, " + stepMillis
			+ ")), toUInt64(intDiv(end_millis - if(span_millis = 0, 0, 1), " + stepMillis + ")) + 1) AS spread_bucket)) AS spread_samples";
	}

	/**
	 * Builds the rows a percentile is read from: one row per non-empty histogram bucket with its count as weight, and
	 * one weighted 0 for the observations that were not above zero.
	 *
	 * @param extraSelect a further column to select besides the groups, such as the time bucket; may be empty
	 */
	private String bucketRows(Scope scope, Rollup rollup, String extraSelect) {
		List<String> prefix = new ArrayList<>();
		if (!extraSelect.isEmpty()) {
			prefix.add(extraSelect);
		}
		prefix.addAll(scope.groupColumns());
		String lead = prefix.isEmpty() ? "" : String.join(", ", prefix) + ", ";
		return "SELECT " + lead + BUCKET_VALUE + " AS " + VALUE_COLUMN + ", " + rollup.bucketCount() + " AS "
			+ WEIGHT_COLUMN + "\n" + scope.from(rollup.buckets(), rollup, List.of())
			+ "\nUNION ALL\nSELECT " + lead + "toFloat64(0) AS " + VALUE_COLUMN + ", " + rollup.zeroCount() + " AS "
			+ WEIGHT_COLUMN + "\n" + scope.from(rollup.samples(), rollup, List.of(rollup.zeroCount() + " > 0"));
	}

	/**
	 * Combines weights per series before joining labels so repeated observations need only one lookup per bucket.
	 *
	 * @param scope the metric, project, and label filters
	 * @param rollup the source of the bucket and zero counts
	 */
	private String tableBucketRows(Scope scope, Rollup rollup) {
		List<String> groups = scope.groupColumns();
		String range = " WHERE " + SERIES_SCOPE + " AND " + timeRange(rollup);
		return "SELECT " + String.join(", ", groups) + ", " + VALUE_COLUMN + ", " + WEIGHT_COLUMN + " FROM (\n"
			+ "SELECT fingerprint, " + BUCKET_VALUE + " AS " + VALUE_COLUMN + ", sum(" + rollup.bucketCount() + ") AS "
			+ WEIGHT_COLUMN + " FROM " + rollup.buckets() + range + " GROUP BY fingerprint, idx"
			+ "\nUNION ALL\nSELECT fingerprint, toFloat64(0) AS " + VALUE_COLUMN + ", sum(" + rollup.zeroCount()
			+ ") AS " + WEIGHT_COLUMN + " FROM " + rollup.samples() + range + " AND " + rollup.zeroCount() + " > 0"
			+ " GROUP BY fingerprint\n) AS buckets" + scope.seriesJoin(scope.seriesWhere());
	}

	private static String timeRange(Rollup rollup) {
		return rollup.timeColumn() + " >= fromUnixTimestamp64Milli({from:Int64}) AND " + rollup.timeColumn()
			+ " < fromUnixTimestamp64Milli({to:Int64})";
	}

	/**
	 * Builds a time series of several metrics: one row per bucket and group carrying a column per metric. Sample
	 * aggregations and percentiles read different tables, so each kind is its own subquery per bucket and group, and
	 * the two are joined on the bucket and group columns. Groups are ranked by the first metric.
	 */
	private CompiledQuery compileMultiSeries(List<String> groupBy, List<TableColumns.Column> columns, MetricKind kind,
		Scope scope, Rollup rollup, QueryWindow window, Map<String, String> serverSettings) {
		List<String> groupColumns = scope.groupColumns();
		long step = window.interval().seconds();
		String bucket = QueryColumns.bucketExpression("toUnixTimestamp(" + rollup.timeColumn() + ")", step);
		List<String> keyColumns = new ArrayList<>(groupColumns);
		keyColumns.addFirst(QueryColumns.BUCKET);
		List<String> sampleSelect = new ArrayList<>(keyColumns);
		sampleSelect.set(0, bucket + " AS " + QueryColumns.BUCKET);
		List<String> percentileSelect = new ArrayList<>(keyColumns);
		boolean spread = spreads(kind, rollup);
		boolean anySample = false;
		boolean anyPercentile = false;
		for (int index = 0; index < columns.size(); index++) {
			TableColumns.Column column = columns.get(index);
			if (column.aggregation().isPercentile()) {
				anyPercentile = true;
				percentileSelect.add(quantile(column.aggregation()) + " AS " + QueryColumns.metricAlias(index));
			} else {
				anySample = true;
				sampleSelect.add(aggregate(column.aggregation(), column.per(), kind, rollup, false, spread) + " AS "
					+ QueryColumns.metricAlias(index));
			}
		}
		String groupClause = "\nGROUP BY " + String.join(", ", keyColumns);
		String samples = !anySample ? null : "SELECT " + String.join(", ", sampleSelect) + "\n"
			+ scope.from(spread ? spreadSamples(window) : rollup.samples(), rollup, List.of()) + groupClause;
		String percentiles = !anyPercentile ? null : "SELECT " + String.join(", ", percentileSelect) + "\nFROM (\n"
			+ bucketRows(scope, rollup, bucket + " AS " + QueryColumns.BUCKET) + "\n)" + groupClause;
		List<String> outer = new ArrayList<>(keyColumns);
		for (int index = 0; index < columns.size(); index++) {
			outer.add(QueryColumns.metricAlias(index));
		}
		String source;
		if (samples != null && percentiles != null) {
			source = "(\n" + samples + "\n) AS samples FULL OUTER JOIN (\n" + percentiles + "\n) AS percentiles USING ("
				+ String.join(", ", keyColumns) + ")";
		} else {
			source = "(\n" + (samples != null ? samples : percentiles) + "\n)";
		}
		String sql = "SELECT " + String.join(", ", outer) + "\nFROM " + source;
		sql = SeriesRanking.wrapMetrics(sql, groupColumns,
			columns.stream().map(TableColumns.Column::aggregation).toList(),
			columns.getFirst().aggregation().summedAcrossBuckets(), queryProperties.maxGroups());
		return new CompiledQuery(sql, scope.parameters, window.fromMillis(), window.toMillis(), window.interval(), null,
			groupBy, rollup.rolledUp(), serverSettings, columns.stream().map(TableColumns.Column::key).toList(),
			columns.stream().map(TableColumns.Column::aggregation).toList(), 0, QuerySource.METRICS, false, window.previous());
	}

	/**
	 * Builds a table query: one row per group over the whole range. Sample aggregations and percentiles come from
	 * different tables, so each kind is its own subquery and they are joined on the group.
	 */
	private CompiledQuery compileTable(QueryRequest request, List<String> groupBy, TableColumns.TablePlan plan,
		MetricKind kind, Scope scope, Rollup rollup, QueryWindow window, Map<String, String> serverSettings) {
		List<TableColumns.Column> columns = plan.columns();
		int limit = plan.limit();
		scope.parameters.put("limit", limit);
		List<String> groupColumns = scope.groupColumns();
		List<String> sampleSelect = new ArrayList<>(groupColumns);
		List<String> percentileSelect = new ArrayList<>(groupColumns);
		for (int index = 0; index < columns.size(); index++) {
			TableColumns.Column column = columns.get(index);
			if (column.aggregation().isPercentile()) {
				percentileSelect.add(quantile(column.aggregation()) + " AS " + QueryColumns.metricAlias(index));
			} else {
				sampleSelect.add(aggregate(column.aggregation(), column.per(), kind, rollup, true, false) + " AS "
					+ QueryColumns.metricAlias(index));
			}
		}
		String groupClause = groupColumns.isEmpty() ? "" : "\nGROUP BY " + String.join(", ", groupColumns);
		String samples = sampleSelect.size() == groupColumns.size() ? null
			: "SELECT " + String.join(", ", sampleSelect) + "\n" + scope.from(rollup.samples(), rollup, List.of())
				+ groupClause;
		String percentiles = null;
		if (percentileSelect.size() > groupColumns.size()) {
			boolean groupedRaw = rollup == Rollup.RAW && !groupColumns.isEmpty();
			String rows = groupedRaw ? tableBucketRows(scope, rollup) : bucketRows(scope, rollup, "");
			percentiles = "SELECT " + String.join(", ", percentileSelect) + "\nFROM (\n" + rows + "\n)" + groupClause;
			if (groupedRaw) {
				serverSettings = new LinkedHashMap<>(serverSettings);
				serverSettings.put("max_threads", "2");
			}
		}
		List<String> outer = new ArrayList<>(groupColumns);
		for (int index = 0; index < columns.size(); index++) {
			outer.add(QueryColumns.metricAlias(index));
		}
		if (!groupColumns.isEmpty()) {
			outer.add("toInt64(count() OVER ()) AS " + QueryColumns.TOTAL_ROWS);
		}
		String source;
		if (samples != null && percentiles != null) {
			String join = groupColumns.isEmpty() ? "CROSS JOIN" : "FULL OUTER JOIN";
			String using = groupColumns.isEmpty() ? "" : " USING (" + String.join(", ", groupColumns) + ")";
			source = "(\n" + samples + "\n) AS samples " + join + " (\n" + percentiles + "\n) AS percentiles" + using;
		} else {
			source = "(\n" + (samples != null ? samples : percentiles) + "\n)";
		}
		String sql = "SELECT " + String.join(", ", outer) + "\nFROM " + source + "\nORDER BY "
			+ tableColumns.order(request, columns, groupBy) + "\nLIMIT {limit:UInt32}";
		List<String> metricKeys = columns.stream().map(TableColumns.Column::key).toList();
		return new CompiledQuery(sql, scope.parameters, window.fromMillis(), window.toMillis(), null, null, groupBy,
			rollup.rolledUp(), serverSettings, metricKeys, columns.stream().map(TableColumns.Column::aggregation).toList(),
			limit, QuerySource.METRICS, false, window.previous());
	}

	/**
	 * The label conditions and group columns of one query, and the SQL that scopes a sample table to them.
	 */
	private final class Scope {

		private final Map<String, Object> parameters;
		private final List<String> groupBy;
		private final List<String> conditions = new ArrayList<>();
		private final Map<String, String> keyParameters = new LinkedHashMap<>();

		private Scope(Map<String, Object> parameters, List<String> groupBy) {
			this.parameters = parameters;
			this.groupBy = groupBy;
			groupBy.forEach(this::label);
		}

		/** The expression that reads a label of a series as text; a missing label reads as the empty string. */
		private String label(String key) {
			String parameter = keyParameters.computeIfAbsent(key, (ignored) -> "labelKey" + keyParameters.size());
			parameters.put(parameter, key);
			return "labels[{" + parameter + ":String}]";
		}

		private List<String> groupColumns() {
			List<String> columns = new ArrayList<>();
			for (int index = 0; index < groupBy.size(); index++) {
				columns.add(QueryColumns.groupAlias(index));
			}
			return columns;
		}

		/**
		 * Builds {@code FROM ... WHERE ...} over a sample table. Without a {@code group_by} the label filters are a
		 * fingerprint subquery; with one, the samples are joined to the series that match them, which also carry the
		 * group columns.
		 */
		private String from(String table, Rollup rollup, List<String> extraConditions) {
			StringBuilder sql = new StringBuilder("FROM ").append(table);
			List<String> where = new ArrayList<>();
			where.add(SERIES_SCOPE);
			where.add(timeRange(rollup));
			String seriesWhere = seriesWhere();
			if (groupBy.isEmpty()) {
				if (!conditions.isEmpty()) {
					where.add("fingerprint IN (SELECT fingerprint FROM metric_series WHERE " + seriesWhere + ")");
				}
			} else {
				sql.append(seriesJoin(seriesWhere));
			}
			where.addAll(extraConditions);
			return sql.append("\nWHERE ").append(String.join(" AND ", where)).toString();
		}
		private String seriesWhere() {
			return SERIES_SCOPE + conditions.stream().map((condition) -> " AND " + condition).reduce("", String::concat);
		}

		private String seriesJoin(String seriesWhere) {
			List<String> select = new ArrayList<>();
			for (int index = 0; index < groupBy.size(); index++) {
				select.add("any(" + label(groupBy.get(index)) + ") AS " + QueryColumns.groupAlias(index));
			}
			return " INNER JOIN (SELECT fingerprint, " + String.join(", ", select) + " FROM metric_series WHERE "
				+ seriesWhere + " GROUP BY fingerprint) AS series USING (fingerprint)";
		}

	}

	/**
	 * The table family a query reads and the expressions that reduce its columns. The raw tables hold one row per
	 * point; a rollup holds one row per series and window, so the same reduction reads different columns.
	 */
	private enum Rollup {

		RAW("metric_samples", "metric_buckets", "timestamp", 1, "sum(value)", "sum(count)",
			"min(min)", "max(max)", "argMax(value, timestamp)", "count", "zero_count", "sum(duration_ms) / 1000"),
		FIVE_MINUTES("metric_samples_5m", "metric_buckets_5m", "start", FIVE_MINUTES_SECONDS, "sum(value_sum)",
			"sum(observation_count)", "min(value_min)", "max(value_max)",
			"argMaxMerge(value_last)", "observations", "zero_observations", "sum(window_seconds)"),
		HOURLY("metric_samples_1h", "metric_buckets_1h", "start", ONE_HOUR_SECONDS, "sum(value_sum)", "sum(observation_count)",
			"min(value_min)", "max(value_max)", "argMaxMerge(value_last)", "observations",
			"zero_observations", "sum(window_seconds)"),
		DAILY("metric_samples_1d", "metric_buckets_1d", "start", ONE_DAY_SECONDS, "sum(value_sum)", "sum(observation_count)",
			"min(value_min)", "max(value_max)", "argMaxMerge(value_last)", "observations",
			"zero_observations", "sum(window_seconds)");

		private final String samples;
		private final String buckets;
		private final String timeColumn;
		private final long seconds;
		private final String sumValue;
		private final String sumObservations;
		private final String minValue;
		private final String maxValue;
		private final String lastValue;
		private final String bucketCountColumn;
		private final String zeroColumn;
		private final String sumSeconds;

		Rollup(String samples, String buckets, String timeColumn, long seconds, String sumValue, String sumObservations,
			String minValue, String maxValue, String lastValue, String bucketCountColumn,
			String zeroColumn, String sumSeconds) {
			this.samples = samples;
			this.buckets = buckets;
			this.timeColumn = timeColumn;
			this.seconds = seconds;
			this.sumValue = sumValue;
			this.sumObservations = sumObservations;
			this.minValue = minValue;
			this.maxValue = maxValue;
			this.lastValue = lastValue;
			this.bucketCountColumn = bucketCountColumn;
			this.zeroColumn = zeroColumn;
			this.sumSeconds = sumSeconds;
		}

		private boolean rolledUp() {
			return this != RAW;
		}

		private String samples() {
			return samples;
		}

		private String buckets() {
			return buckets;
		}

		private String timeColumn() {
			return timeColumn;
		}

		private String sumValue() {
			return sumValue;
		}

		private String sumObservations() {
			return sumObservations;
		}

		private String minValue() {
			return minValue;
		}

		private String maxValue() {
			return maxValue;
		}

		private String lastValue() {
			return lastValue;
		}

		/** The weight of one bucket row: the plain count column, to be summed by the caller's grouping. */
		private String bucketCount() {
			return bucketCountColumn;
		}

		/**
		 * The seconds the grouped points cover, for a rate. Points are stamped at the end of their window, so the time
		 * since the bucket start says nothing about what a partial bucket covers; the stored window lengths do. Series
		 * that report in parallel are averaged so that combining them does not multiply the time. Never below a
		 * millisecond, so a group without points reads 0 rather than dividing by zero.
		 */
		private String coveredSeconds() {
			return "greatest(0.001, " + sumSeconds + " / greatest(1, uniqExact(fingerprint)))";
		}

		/** The raw column holding observations that were not above zero, never aggregated. */
		private String zeroCount() {
			return zeroColumn;
		}
	}
}
