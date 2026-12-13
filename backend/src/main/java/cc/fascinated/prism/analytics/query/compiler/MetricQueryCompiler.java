package cc.fascinated.prism.analytics.query.compiler;

import static cc.fascinated.prism.analytics.query.compiler.QueryErrors.invalid;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.validation.MetricBuckets;
import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryFilter;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.validation.PropertyKeys;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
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
	private static final Set<Aggregation> METRIC_AGGREGATIONS = EnumSet.of(Aggregation.SUM, Aggregation.RATE,
		Aggregation.AVG, Aggregation.MIN, Aggregation.MAX, Aggregation.LATEST, Aggregation.P50, Aggregation.P90,
		Aggregation.P95, Aggregation.P99);
	private static final Map<MetricKind, Set<Aggregation>> KIND_AGGREGATIONS = Map.of(
		MetricKind.COUNTER, EnumSet.of(Aggregation.SUM, Aggregation.RATE, Aggregation.AVG, Aggregation.MIN,
			Aggregation.MAX, Aggregation.LATEST),
		MetricKind.GAUGE, EnumSet.of(Aggregation.LATEST, Aggregation.AVG, Aggregation.MIN, Aggregation.MAX),
		MetricKind.HISTOGRAM, EnumSet.of(Aggregation.SUM, Aggregation.RATE, Aggregation.AVG, Aggregation.MIN,
			Aggregation.MAX, Aggregation.P50, Aggregation.P90, Aggregation.P95, Aggregation.P99));
	private static final Pattern METRIC_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_.]*");
	private static final long FIVE_MINUTES_SECONDS = QueryInterval.FIVE_MINUTES.seconds();
	private static final long ONE_HOUR_SECONDS = QueryInterval.ONE_HOUR.seconds();
	private static final long ONE_DAY_SECONDS = QueryInterval.ONE_DAY.seconds();
	private static final String BUCKET_COLUMN = SeriesRanking.BUCKET_COLUMN;
	private static final String METRIC_COLUMN = SeriesRanking.METRIC_COLUMN;
	private static final String VALUE_COLUMN = "bucket_value";
	private static final String WEIGHT_COLUMN = "bucket_weight";
	private static final String TOTAL_ROWS_COLUMN = "total_rows";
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

		boolean series = TableColumns.isSeries(request);
		boolean table = request.metrics() != null && !series;
		List<TableColumns.Column> columns = List.of();
		Aggregation aggregation = null;
		RatePer ratePer = null;
		if (table || series) {
			TableColumns.PropertyRule propertyRule = (columnAggregation, property, fieldName) -> {
				if (property != null) {
					throw invalid(fieldName + " cannot be used with source metrics");
				}
			};
			columns = series ? tableColumns.parseSeries(request, groupBy, propertyRule)
				: tableColumns.parse(request, groupBy, propertyRule);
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
		Rollup rollup;
		if (table) {
			TableSource source = tableSource(window);
			rollup = source.rollup();
			window = source.window();
		} else {
			rollup = rollupFor(window.interval().seconds());
		}

		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("metric", metric);
		parameters.put("from", window.fromEpoch());
		parameters.put("to", window.toEpoch());
		Scope scope = new Scope(parameters, groupBy);
		for (int index = 0; index < filters.size(); index++) {
			scope.conditions.add(filterSql.compile(filters.get(index), "filter" + index, parameters,
				(field) -> scope.label(requireLabelKey(field, "filters[].property")),
				(field) -> "accurateCastOrNull(" + scope.label(requireLabelKey(field, "filters[].property"))
					+ ", 'Float64')"));
		}
		Map<String, String> serverSettings = Map.of("prefer_column_name_to_alias", "1", "join_use_nulls", "1");
		if (table) {
			return compileTable(request, groupBy, columns, kind, scope, rollup, window, serverSettings);
		}
		if (series) {
			return compileMultiSeries(groupBy, columns, kind, scope, rollup, window, serverSettings);
		}
		String sql = seriesSql(aggregation, ratePer, kind, scope, rollup, window);
		return new CompiledQuery(sql, parameters, window.fromEpoch(), window.toEpoch(), window.interval(), aggregation,
			groupBy, rollup.rolledUp(), serverSettings, List.of(), List.of(), 0, QuerySource.METRICS);
	}

	private static void rejectUnsupported(QueryRequest request) {
		String unsupported = request.eventName() != null ? "event_name"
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
		if (metric.length() > ingestProperties.maxMetricNameLength() || !METRIC_NAME.matcher(metric).matches()) {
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
			throw invalid(fieldName + " must be one of: sum, rate, avg, min, max, latest, p50, p90, p95, p99");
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
	private TableSource tableSource(QueryWindow window) {
		for (Rollup rollup : List.of(Rollup.DAILY, Rollup.HOURLY, Rollup.FIVE_MINUTES)) {
			if (window.fromEpoch() % rollup.seconds == 0 && window.toEpoch() % rollup.seconds == 0) {
				return new TableSource(rollup, window);
			}
		}
		return new TableSource(Rollup.RAW, window);
	}

	private record TableSource(Rollup rollup, QueryWindow window) {
	}

	/**
	 * Builds the aggregation over the samples of one bucket and group.
	 *
	 * @param table whether the query is a table query, where an empty result must read as no value for aggregations
	 *              that have no neutral value
	 */
	private static String aggregate(Aggregation aggregation, RatePer per, String windowSeconds, MetricKind kind,
		Rollup rollup, boolean table) {
		String reduced = switch (aggregation) {
			case SUM -> rollup.sumValue();
			case RATE -> per.scale(kind == MetricKind.HISTOGRAM ? rollup.sumObservations() : rollup.sumValue(),
				windowSeconds);
			case AVG -> "if(" + rollup.sumObservations() + " = 0, NULL, " + rollup.sumValue() + " / "
				+ rollup.sumObservations() + ")";
			case MIN -> rollup.minValue();
			case MAX -> rollup.maxValue();
			case LATEST -> rollup.lastValue();
			default -> throw new IllegalStateException("not a sample aggregation: " + aggregation);
		};
		boolean noNeutralValue = aggregation == Aggregation.MIN || aggregation == Aggregation.MAX
			|| aggregation == Aggregation.LATEST;
		return table && noNeutralValue ? "if(count() = 0, NULL, " + reduced + ")" : reduced;
	}

	private static boolean isPercentile(Aggregation aggregation) {
		return aggregation == Aggregation.P50 || aggregation == Aggregation.P90 || aggregation == Aggregation.P95
			|| aggregation == Aggregation.P99;
	}

	private static String quantile(Aggregation aggregation) {
		String level = switch (aggregation) {
			case P50 -> "0.5";
			case P90 -> "0.9";
			case P95 -> "0.95";
			default -> "0.99";
		};
		return "quantileExactWeighted(" + level + ")(" + VALUE_COLUMN + ", " + WEIGHT_COLUMN + ")";
	}

	/**
	 * Builds a time series query: one row per bucket and group, ranked and cut to the group limit when grouped.
	 */
	private String seriesSql(Aggregation aggregation, RatePer per, MetricKind kind, Scope scope, Rollup rollup,
		QueryWindow window) {
		List<String> groupColumns = scope.groupColumns();
		String bucket = "intDiv(toUnixTimestamp(" + rollup.timeColumn() + "), " + window.interval().seconds() + ") * "
			+ window.interval().seconds();
		List<String> groupByColumns = new ArrayList<>(groupColumns);
		groupByColumns.addFirst(BUCKET_COLUMN);
		String sql;
		if (isPercentile(aggregation)) {
			sql = "SELECT " + String.join(", ", groupByColumns) + ", " + quantile(aggregation) + " AS " + METRIC_COLUMN
				+ "\nFROM (\n" + bucketRows(scope, rollup, bucket + " AS " + BUCKET_COLUMN) + "\n)\nGROUP BY "
				+ String.join(", ", groupByColumns);
		} else {
			String reduced = aggregate(aggregation, per, RatePer.bucketSeconds(BUCKET_COLUMN, window.interval().seconds()), kind,
				rollup, false);
			List<String> select = new ArrayList<>();
			select.add(bucket + " AS " + BUCKET_COLUMN);
			select.addAll(groupColumns);
			select.add(reduced + " AS " + METRIC_COLUMN);
			sql = "SELECT " + String.join(", ", select) + "\n" + scope.from(rollup.samples(), rollup, List.of())
				+ "\nGROUP BY " + String.join(", ", groupByColumns);
		}
		if (groupColumns.isEmpty()) {
			return sql + "\nORDER BY " + BUCKET_COLUMN;
		}
		return SeriesRanking.wrap(sql, groupColumns, aggregation == Aggregation.SUM || aggregation == Aggregation.RATE,
			queryProperties.maxGroups());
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
	 * Builds a time series of several metrics: one row per bucket and group carrying a column per metric. Sample
	 * aggregations and percentiles read different tables, so each kind is its own subquery per bucket and group, and
	 * the two are joined on the bucket and group columns. Groups are ranked by the first metric.
	 */
	private CompiledQuery compileMultiSeries(List<String> groupBy, List<TableColumns.Column> columns, MetricKind kind,
		Scope scope, Rollup rollup, QueryWindow window, Map<String, String> serverSettings) {
		List<String> groupColumns = scope.groupColumns();
		long step = window.interval().seconds();
		String bucket = "intDiv(toUnixTimestamp(" + rollup.timeColumn() + "), " + step + ") * " + step;
		List<String> keyColumns = new ArrayList<>(groupColumns);
		keyColumns.addFirst(BUCKET_COLUMN);
		List<String> sampleSelect = new ArrayList<>(keyColumns);
		sampleSelect.set(0, bucket + " AS " + BUCKET_COLUMN);
		List<String> percentileSelect = new ArrayList<>(keyColumns);
		boolean anySample = false;
		boolean anyPercentile = false;
		for (int index = 0; index < columns.size(); index++) {
			TableColumns.Column column = columns.get(index);
			if (isPercentile(column.aggregation())) {
				anyPercentile = true;
				percentileSelect.add(quantile(column.aggregation()) + " AS m" + index);
			} else {
				anySample = true;
				sampleSelect.add(aggregate(column.aggregation(), column.per(), RatePer.bucketSeconds(BUCKET_COLUMN, step),
					kind, rollup, false) + " AS m" + index);
			}
		}
		String groupClause = "\nGROUP BY " + String.join(", ", keyColumns);
		String samples = !anySample ? null : "SELECT " + String.join(", ", sampleSelect) + "\n"
			+ scope.from(rollup.samples(), rollup, List.of()) + groupClause;
		String percentiles = !anyPercentile ? null : "SELECT " + String.join(", ", percentileSelect) + "\nFROM (\n"
			+ bucketRows(scope, rollup, bucket + " AS " + BUCKET_COLUMN) + "\n)" + groupClause;
		List<String> outer = new ArrayList<>(keyColumns);
		for (int index = 0; index < columns.size(); index++) {
			outer.add("m" + index);
		}
		String source;
		if (samples != null && percentiles != null) {
			source = "(\n" + samples + "\n) AS samples FULL OUTER JOIN (\n" + percentiles + "\n) AS percentiles USING ("
				+ String.join(", ", keyColumns) + ")";
		} else {
			source = "(\n" + (samples != null ? samples : percentiles) + "\n)";
		}
		String sql = "SELECT " + String.join(", ", outer) + "\nFROM " + source;
		Aggregation first = columns.getFirst().aggregation();
		if (groupColumns.isEmpty()) {
			sql += "\nORDER BY " + BUCKET_COLUMN;
		} else {
			sql = SeriesRanking.wrapMetrics(sql, groupColumns, columns.size(),
				first == Aggregation.SUM || first == Aggregation.RATE, queryProperties.maxGroups());
		}
		return new CompiledQuery(sql, scope.parameters, window.fromEpoch(), window.toEpoch(), window.interval(), null,
			groupBy, rollup.rolledUp(), serverSettings, columns.stream().map(TableColumns.Column::key).toList(),
			columns.stream().map(TableColumns.Column::aggregation).toList(), 0, QuerySource.METRICS);
	}

	/**
	 * Builds a table query: one row per group over the whole range. Sample aggregations and percentiles come from
	 * different tables, so each kind is its own subquery and they are joined on the group.
	 */
	private CompiledQuery compileTable(QueryRequest request, List<String> groupBy, List<TableColumns.Column> columns,
		MetricKind kind, Scope scope, Rollup rollup, QueryWindow window, Map<String, String> serverSettings) {
		int limit = request.limit() == null ? queryProperties.maxGroups() : request.limit();
		scope.parameters.put("limit", limit);
		String windowSeconds = RatePer.windowSeconds(window.fromEpoch(), window.toEpoch());
		List<String> groupColumns = scope.groupColumns();
		List<String> sampleSelect = new ArrayList<>(groupColumns);
		List<String> percentileSelect = new ArrayList<>(groupColumns);
		for (int index = 0; index < columns.size(); index++) {
			TableColumns.Column column = columns.get(index);
			if (isPercentile(column.aggregation())) {
				percentileSelect.add(quantile(column.aggregation()) + " AS m" + index);
			} else {
				sampleSelect.add(aggregate(column.aggregation(), column.per(), windowSeconds, kind, rollup, true) + " AS m"
					+ index);
			}
		}
		String groupClause = groupColumns.isEmpty() ? "" : "\nGROUP BY " + String.join(", ", groupColumns);
		String samples = sampleSelect.size() == groupColumns.size() ? null
			: "SELECT " + String.join(", ", sampleSelect) + "\n" + scope.from(rollup.samples(), rollup, List.of())
				+ groupClause;
		String percentiles = percentileSelect.size() == groupColumns.size() ? null
			: "SELECT " + String.join(", ", percentileSelect) + "\nFROM (\n" + bucketRows(scope, rollup, "") + "\n)"
				+ groupClause;
		List<String> outer = new ArrayList<>(groupColumns);
		for (int index = 0; index < columns.size(); index++) {
			outer.add("m" + index);
		}
		if (!groupColumns.isEmpty()) {
			outer.add("count() OVER () AS " + TOTAL_ROWS_COLUMN);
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
		return new CompiledQuery(sql, scope.parameters, window.fromEpoch(), window.toEpoch(), null, null, groupBy,
			rollup.rolledUp(), serverSettings, metricKeys, columns.stream().map(TableColumns.Column::aggregation).toList(),
			limit, QuerySource.METRICS);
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
				columns.add("group" + index);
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
			where.add(rollup.timeColumn() + " >= toDateTime({from:Int64}, 'UTC') AND " + rollup.timeColumn()
				+ " < toDateTime({to:Int64}, 'UTC')");
			String seriesWhere = SERIES_SCOPE + conditions.stream().map((condition) -> " AND " + condition)
				.reduce("", String::concat);
			if (groupBy.isEmpty()) {
				if (!conditions.isEmpty()) {
					where.add("fingerprint IN (SELECT fingerprint FROM metric_series WHERE " + seriesWhere + ")");
				}
			} else {
				List<String> select = new ArrayList<>();
				for (int index = 0; index < groupBy.size(); index++) {
					select.add("any(" + label(groupBy.get(index)) + ") AS group" + index);
				}
				sql.append(" INNER JOIN (SELECT fingerprint, ").append(String.join(", ", select))
					.append(" FROM metric_series WHERE ").append(seriesWhere).append(" GROUP BY fingerprint) AS series")
					.append(" USING (fingerprint)");
			}
			where.addAll(extraConditions);
			return sql.append("\nWHERE ").append(String.join(" AND ", where)).toString();
		}
	}

	/**
	 * The table family a query reads and the expressions that reduce its columns. The raw tables hold one row per
	 * point; a rollup holds one row per series and window, so the same reduction reads different columns.
	 */
	private enum Rollup {

		RAW("metric_samples", "metric_buckets", "timestamp", 1, "sum(value)", "sum(count)",
			"min(min)", "max(max)", "argMax(value, timestamp)", "count", "zero_count"),
		FIVE_MINUTES("metric_samples_5m", "metric_buckets_5m", "start", FIVE_MINUTES_SECONDS, "sum(value_sum)",
			"sum(observation_count)", "min(value_min)", "max(value_max)",
			"argMaxMerge(value_last)", "observations", "zero_observations"),
		HOURLY("metric_samples_1h", "metric_buckets_1h", "start", ONE_HOUR_SECONDS, "sum(value_sum)", "sum(observation_count)",
			"min(value_min)", "max(value_max)", "argMaxMerge(value_last)", "observations",
			"zero_observations"),
		DAILY("metric_samples_1d", "metric_buckets_1d", "start", ONE_DAY_SECONDS, "sum(value_sum)", "sum(observation_count)",
			"min(value_min)", "max(value_max)", "argMaxMerge(value_last)", "observations",
			"zero_observations");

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

		Rollup(String samples, String buckets, String timeColumn, long seconds, String sumValue, String sumObservations,
			String minValue, String maxValue, String lastValue, String bucketCountColumn,
			String zeroColumn) {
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

		/** The raw column holding observations that were not above zero, never aggregated. */
		private String zeroCount() {
			return zeroColumn;
		}
	}
}
