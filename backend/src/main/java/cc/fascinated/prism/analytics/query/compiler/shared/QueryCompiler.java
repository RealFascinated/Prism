package cc.fascinated.prism.analytics.query.compiler.shared;

import static cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors.invalid;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import cc.fascinated.prism.analytics.ingest.validation.metric.MetricKind;
import cc.fascinated.prism.analytics.query.compiler.metric.MetricQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.metric.SeriesRanking;
import cc.fascinated.prism.analytics.query.compiler.metric.UsageMetric;
import cc.fascinated.prism.analytics.query.compiler.shared.model.Aggregation;
import cc.fascinated.prism.analytics.query.compiler.shared.model.QueryInterval;
import cc.fascinated.prism.analytics.query.compiler.shared.model.QuerySource;
import cc.fascinated.prism.analytics.query.compiler.shared.model.RatePer;
import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScope;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindow;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindows;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.validation.Identifier;
import cc.fascinated.prism.common.validation.PropertyKeys;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.actor.QueryCohort;
import cc.fascinated.prism.analytics.query.dto.QueryFilter;
import cc.fascinated.prism.analytics.query.dto.QueryInner;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Turns a structured query into the parameterised SQL of the source it reads: ClickHouse for events and Postgres for
 * {@code source: usage}; metrics queries are compiled by {@link MetricQueryCompiler}. It never puts a request value
 * into the text: values travel as query parameters, and the only request-derived text is a property key that passed
 * {@link PropertyKeys} (letters, digits and underscores), quoted as an identifier. The project id is a parameter the
 * caller takes from the access check, never from the request.
 *
 * <p>A query is answered from {@code events_hourly} when the rollup has everything it needs; see
 * {@link #rollupShape}. Buckets are whole: the range is rounded outward to bucket boundaries, so the rollup
 * and the raw table return the same numbers. Every query reads its table once: a grouped time series ranks the groups
 * from the same aggregation that draws the series.
 */
@Component
public class QueryCompiler {

	/** An envelope column that can be grouped, filtered and suggested on besides properties. */
	public static final String ACTOR_FIELD = "actor_id";

	/** The event name column; it can be grouped and filtered on, which makes it a reserved name for properties. */
	public static final String EVENT_FIELD = "event_name";

	/** The envelope column holding the kind of the actor in {@link #ACTOR_FIELD}. */
	public static final String ACTOR_KIND_FIELD = "actor_kind";

	/**
	 * An actor's identity: its id is only unique within its kind, so distinct counts, cohort membership and shares
	 * count these pairs.
	 */
	private static final String ACTOR_TUPLE = ACTOR_KIND_FIELD + ", " + ACTOR_FIELD;
	private static final String ACTOR_KIND_FILTER = ACTOR_KIND_FIELD + " = {actorKind:String}";
	private static final String INNER_METRIC_COLUMN = "inner_metric";
	private static final Set<Aggregation> OUTER_AGGREGATIONS = EnumSet.of(Aggregation.COUNT, Aggregation.SUM,
		Aggregation.AVG, Aggregation.MIN, Aggregation.MAX, Aggregation.P50, Aggregation.P90, Aggregation.P95, Aggregation.P99);
	private static final String COHORT_SIZE = "cohort_size";
	private static final String ROLLUP_TIME_RANGE = "hour >= fromUnixTimestamp64Milli({from:Int64}) AND hour < fromUnixTimestamp64Milli({to:Int64})";
	private static final String TIME_RANGE = "timestamp >= fromUnixTimestamp64Milli({from:Int64}) AND timestamp < fromUnixTimestamp64Milli({to:Int64})";
	private static final String CURRENT_PERIOD = "timestamp >= fromUnixTimestamp64Milli({periodFrom:Int64})";
	private static final String PREVIOUS_PERIOD = "timestamp < fromUnixTimestamp64Milli({periodFrom:Int64})";
	private static final String PROJECT_ONLY_FILTER = "project_id = {projectId:UUID}";
	private static final String PROJECT_FILTER = "project_id = {projectId:UUID} AND event_name = {eventName:String}";

	private final QueryProperties queryProperties;
	private final IngestProperties ingestProperties;
	private final QueryWindows windows;
	private final FilterSql filterSql;
	private final TableColumns tableColumns;
	private final MetricQueryCompiler metricCompiler;
	private final ServerScopeResolver serverScopeResolver;
	private final Clock clock;

	public static List<String> outerAggregationNames() {
		return OUTER_AGGREGATIONS.stream().map(Aggregation::wireName).toList();
	}

	public QueryCompiler(QueryProperties queryProperties, IngestProperties ingestProperties, QueryWindows windows,
		FilterSql filterSql, TableColumns tableColumns, MetricQueryCompiler metricCompiler,
		ServerScopeResolver serverScopeResolver, Clock clock) {
		this.queryProperties = queryProperties;
		this.ingestProperties = ingestProperties;
		this.windows = windows;
		this.filterSql = filterSql;
		this.tableColumns = tableColumns;
		this.metricCompiler = metricCompiler;
		this.serverScopeResolver = serverScopeResolver;
		this.clock = clock;
	}

	/**
	 * Validates a query and compiles it at the source the request names.
	 *
	 * @param projectId the project from the access check; every row read is scoped to it
	 * @param request   the query from the caller
	 * @return the SQL, its parameters and the shape of its result
	 * @throws ApiException 400 {@code invalid_query} when any part of the query is not acceptable
	 */
	public CompiledQuery compile(UUID projectId, QueryRequest request) {
		return compile(projectId, QuerySource.of(request.source()), request, null, null);
	}

	/**
	 * Validates a query and compiles it at an already resolved source, checking a metrics query against the kind of
	 * its metric.
	 *
	 * @param projectId  the project from the access check; every row read is scoped to it
	 * @param source     the source of the request, resolved once by the caller
	 * @param request    the query from the caller
	 * @param metricKind the kind of the queried metric from {@code metric_series}; {@code null} when it is not known
	 *                   (a dashboard being validated, or a metric without data), which skips the kind check
	 * @param retentionDays the project's retention; {@code null} when it is not known (a dashboard being validated),
	 *                   which lets the rollup answer any window
	 * @return the SQL, its parameters and the shape of its result
	 * @throws ApiException 400 {@code invalid_query} when any part of the query is not acceptable, 400
	 *                      {@code aggregation_not_supported_for_kind} when a metric's kind cannot be reduced that way
	 */
	public CompiledQuery compile(UUID projectId, QuerySource source, QueryRequest request, MetricKind metricKind,
		Integer retentionDays) {
		requireSourceFields(source, request);
		if (request.serverScope() != null && source != QuerySource.EVENTS) {
			throw invalid("server_scope can only be used with source events or actors");
		}
		if (source == QuerySource.USAGE) {
			return compileUsage(projectId, request);
		}
		if (source == QuerySource.METRICS) {
			return metricCompiler.compile(projectId, request, metricKind);
		}
		if (source == QuerySource.ACTORS) {
			throw invalid("actors queries are answered from actor snapshots, not the event compiler");
		}
		if (request.valueBuckets() != null) {
			throw invalid("value_buckets can only be used with source metrics");
		}
		List<QueryFilter> filters = request.filters() == null ? List.of() : request.filters();
		QueryCohort cohort = request.cohort();
		List<QueryFilter> cohortFilters = cohort == null || cohort.filters() == null ? List.of() : cohort.filters();
		if (filters.size() > queryProperties.maxFilters()) {
			throw invalid("filters can have at most " + queryProperties.maxFilters() + " entries");
		}
		if (filters.size() + cohortFilters.size() > queryProperties.maxFilters()) {
			throw invalid("filters and cohort.filters can have at most " + queryProperties.maxFilters()
				+ " entries together");
		}
		String eventName = resolveEventName(request.eventName(), filters);
		requireComparable(request, cohort);
		boolean series = TableColumns.isSeries(request);
		boolean table = request.metrics() != null && !series;
		List<String> groupBy = requireFields(request.groupBy(), "group_by");
		TableColumns.TablePlan tablePlan = table ? tableColumns.parse(request, groupBy, this::requireProperty) : null;
		List<TableColumns.Column> metrics = table ? tablePlan.columns()
			: series ? tableColumns.parseSeries(request, groupBy, this::requireProperty) : List.of();
		if (series) {
			for (int index = 0; index < metrics.size(); index++) {
				rejectShareOfCohort(metrics.get(index).aggregation(), "metrics[" + index + "].aggregation");
			}
		}
		String actorKind = requireActorKind(request.actorKind());
		if (actorKind == null && referencesActorId(request, groupBy, filters, cohortFilters, metrics)) {
			throw invalid("actor_kind is required when actor_id is used");
		}
		Aggregation aggregation = null;
		Stage inner = null;
		RatePer ratePer = null;
		if (!table && !series) {
			if (request.orderBy() != null || request.limit() != null) {
				throw invalid("order_by and limit need metrics");
			}
			if (request.aggregation() == null) {
				throw invalid("aggregation or metrics is required");
			}
			aggregation = WireNamed.parse(Aggregation.class, request.aggregation(), "aggregation");
			rejectShareOfCohort(aggregation, "aggregation");
			ratePer = RatePer.require(aggregation, request.per(), "per");
			if (request.inner() != null) {
				if (!OUTER_AGGREGATIONS.contains(aggregation)) {
					throw invalid("with inner, aggregation must be one of: "
						+ String.join(", ", outerAggregationNames()));
				}
				if (request.property() != null) {
					throw invalid("property belongs in inner when inner is used");
				}
				Aggregation innerAggregation = WireNamed.parse(Aggregation.class, request.inner().aggregation(),
					"inner.aggregation");
				rejectShareOfCohort(innerAggregation, "inner.aggregation");
				if (innerAggregation == Aggregation.RATE) {
					throw invalid("inner.aggregation cannot be rate");
				}
				requireProperty(innerAggregation, request.inner().property(), "inner.property");
				List<String> innerGroupBy = requireFields(request.inner().groupBy(), "inner.group_by");
				if (innerGroupBy.isEmpty()) {
					throw invalid("inner.group_by needs at least one field");
				}
				inner = new Stage(innerAggregation, request.inner().property(), innerGroupBy);
			} else {
				requireProperty(aggregation, request.property(), "property");
			}
		}
		QueryWindow window = windows.resolve(request, table);

		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId.toString());
		if (eventName != null) {
			parameters.put("eventName", eventName);
		}
		parameters.put("from", window.readFromMillis());
		parameters.put("to", window.readToMillis());
		List<String> conditions = new ArrayList<>();
		if (actorKind != null) {
			parameters.put("actorKind", actorKind);
			conditions.add(ACTOR_KIND_FILTER);
		}
		for (int index = 0; index < filters.size(); index++) {
			conditions.add(compileFilter(filters.get(index), "filter" + index, parameters));
		}
		if (request.serverScope() != null) {
			conditions.add(compileServerScope(projectId, request.serverScope(), parameters));
		}
		String cohortWhere = cohort == null ? null : compileCohortWhere(cohort, cohortFilters, actorKind, parameters);
		if (cohortWhere != null) {
			conditions.add("(" + ACTOR_TUPLE + ") IN (SELECT " + ACTOR_TUPLE + " FROM events WHERE " + cohortWhere
				+ " GROUP BY " + ACTOR_TUPLE + ")");
		}

		boolean rollupShape = rollupShape(table || series ? metrics : List.of(), aggregation, request.property(), inner, groupBy,
			filters, cohort, actorKind, request.serverScope());
		long completeFrom = rollupCompleteFromMillis(retentionDays);
		if (table) {
			RollupSql.WholeHours wholeHours = rollupShape && window.previous() == null
				? RollupSql.wholeHours(window.fromMillis(), window.toMillis(), completeFrom) : null;
			return compileTable(request, groupBy, tablePlan, scopeFilter(eventName), conditions, cohortWhere, actorKind,
				window, parameters, wholeHours);
		}
		boolean fromRollup = rollupShape && bucketsFromRollup(window, completeFrom);
		if (series) {
			return compileMultiSeries(groupBy, metrics, scopeFilter(eventName), conditions, window, parameters, fromRollup);
		}
		String sql = seriesSql(aggregation, ratePer, request.property(), groupBy, inner, scopeFilter(eventName), conditions,
			window, fromRollup);
		Map<String, String> serverSettings = inner == null ? Map.of() : innerRowSettings();
		return new CompiledQuery(sql, parameters, window.fromMillis(), window.toMillis(), window.interval(), aggregation,
			groupBy, fromRollup, serverSettings, List.of(), List.of(), 0, QuerySource.EVENTS, false, window.previous());
	}

	/**
	 * Rejects what cannot be answered for a previous period. Groups are ranked and cut by the range they are read in, and
	 * a cohort is the actors that have an event in it, so both would differ from the same query asked for each period.
	 *
	 * @param request the query
	 * @param cohort  the cohort of the query, or {@code null}
	 * @throws ApiException 400 {@code invalid_query} when {@code previous_period} is combined with groups or a cohort
	 */
	private static void requireComparable(QueryRequest request, QueryCohort cohort) {
		if (!Boolean.TRUE.equals(request.previousPeriod())) {
			return;
		}
		if (request.groupBy() != null && !request.groupBy().isEmpty()) {
			throw invalid("previous_period cannot be used with group_by");
		}
		if (cohort != null) {
			throw invalid("previous_period cannot be used with cohort");
		}
	}

	/**
	 * Rejects the options that belong to another source, so a query is never answered as if they were not there.
	 *
	 * @param source  the source of the request
	 * @param request the query
	 * @throws ApiException 400 {@code invalid_query} naming the option that the source does not read
	 */
	public static void requireSourceFields(QuerySource source, QueryRequest request) {
		if (request.metric() != null && source != QuerySource.METRICS) {
			throw invalid("metric can only be used with source metrics; use event_name for events");
		}
		if (request.difference() != null && source != QuerySource.METRICS) {
			throw invalid("difference is only available with source metrics");
		}
		if (source == QuerySource.ACTORS) {
			if (request.previousPeriod() != null) {
				throw invalid("previous_period is not available with the actors source");
			}
			return;
		}
		String actorOnly = request.stream() != null ? "stream"
			: request.horizonDays() != null ? "horizon_days"
			: request.acquisitionDimension() != null ? "acquisition_dimension"
			: request.acquisitionValue() != null ? "acquisition_value" : null;
		if (actorOnly != null) {
			throw invalid(actorOnly + " is available with the actors source only");
		}
	}

	/**
	 * Compiles a query over the project's daily ingest usage. Buckets are whole UTC days and the only reduction is
	 * {@code sum}, so a query is a time series of one counter or a table of one row with a column per counter. The
	 * counter names come from {@link UsageMetric}, never from request text.
	 */
	private CompiledQuery compileUsage(UUID projectId, QueryRequest request) {
		rejectForUsage(request);
		boolean table = request.metrics() != null;
		Aggregation aggregation = null;
		List<UsageMetric> counters = new ArrayList<>();
		List<String> metricKeys = List.of();
		if (table) {
			List<TableColumns.Column> metrics = tableColumns.parse(request, List.of(), this::requireProperty).columns();
			for (int index = 0; index < metrics.size(); index++) {
				String field = "metrics[" + index + "]";
				requireUsageSum(metrics.get(index).aggregation(), field + ".aggregation");
				counters.add(WireNamed.parse(UsageMetric.class, metrics.get(index).property(), field + ".property"));
			}
			metricKeys = metrics.stream().map(TableColumns.Column::key).toList();
		} else {
			if (request.aggregation() == null) {
				throw invalid("aggregation or metrics is required");
			}
			aggregation = WireNamed.parse(Aggregation.class, request.aggregation(), "aggregation");
			requireUsageSum(aggregation, "aggregation");
			counters.add(WireNamed.parse(UsageMetric.class, request.property(), "property"));
		}
		QueryWindow window = windows.resolveUsage(request);
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId);
		QueryWindow previous = window.previous();
		parameters.put("fromDay", usageDay(window.readFromMillis()));
		parameters.put("toDay", usageDay(window.readToMillis()));
		String where = "FROM project_usage WHERE project_id = :projectId AND day >= :fromDay AND day < :toDay";
		String sql;
		if (table) {
			List<String> select = new ArrayList<>();
			if (previous != null) {
				parameters.put("currentFromDay", usageDay(window.fromMillis()));
				parameters.put("currentToDay", usageDay(window.toMillis()));
				parameters.put("previousFromDay", usageDay(previous.fromMillis()));
				parameters.put("previousToDay", usageDay(previous.toMillis()));
			}
			for (int index = 0; index < counters.size(); index++) {
				String counter = counters.get(index).wireName();
				select.add("COALESCE(SUM(" + counter + ")" + (previous == null ? ""
					: " FILTER (WHERE day >= :currentFromDay AND day < :currentToDay)") + ", 0) AS " + QueryColumns.metricAlias(index));
				if (previous != null) {
					select.add("COALESCE(SUM(" + counter + ") FILTER (WHERE day >= :previousFromDay AND day < :previousToDay), 0) AS "
						+ QueryColumns.previousAlias(index));
				}
			}
			sql = "SELECT " + String.join(", ", select) + "\n" + where;
		} else {
			sql = "SELECT (day - DATE '1970-01-01')::bigint * " + QueryWindows.USAGE_DAY_SECONDS + " AS " + QueryColumns.BUCKET
				+ ", COALESCE(SUM(" + counters.getFirst().wireName() + "), 0) AS " + QueryColumns.METRIC + "\n" + where
				+ "\nGROUP BY day\nORDER BY day";
		}
		return new CompiledQuery(sql, parameters, window.fromMillis(), window.toMillis(),
			table ? null : QueryInterval.ONE_DAY, aggregation, List.of(), false, Map.of(), metricKeys, List.of(), 0,
			QuerySource.USAGE, false, window.previous());
	}

	private static LocalDate usageDay(long epochMillis) {
		return LocalDate.ofEpochDay(Math.floorDiv(epochMillis / 1000L, QueryWindows.USAGE_DAY_SECONDS));
	}

	private static void rejectForUsage(QueryRequest request) {
		String unsupported = request.actorKind() != null ? ACTOR_KIND_FIELD
			: request.per() != null ? "per"
			: request.valueBuckets() != null ? "value_buckets"
			: request.minInterval() != null ? "min_interval"
			: request.eventName() != null ? "event_name"
			: request.filters() != null && !request.filters().isEmpty() ? "filters"
			: request.groupBy() != null && !request.groupBy().isEmpty() ? "group_by"
			: request.inner() != null ? "inner"
			: request.cohort() != null ? "cohort"
			: request.orderBy() != null ? "order_by"
			: request.limit() != null ? "limit" : null;
		if (unsupported != null) {
			throw invalid(unsupported + " cannot be used with source usage");
		}
	}

	private static void requireUsageSum(Aggregation aggregation, String fieldName) {
		if (aggregation != Aggregation.SUM) {
			throw invalid(fieldName + " must be sum for source usage");
		}
	}

	private Map<String, String> innerRowSettings() {
		return Map.of("max_rows_to_group_by", Long.toString(queryProperties.maxInnerRows()), "group_by_overflow_mode",
			"throw");
	}

	private static void rejectShareOfCohort(Aggregation aggregation, String fieldName) {
		if (aggregation == Aggregation.SHARE_OF_COHORT) {
			throw invalid(fieldName + " share_of_cohort is only available as a metric of a table query");
		}
	}

	/**
	 * Compiles a time series of several metrics: one pass over {@code events}, or over {@code events_hourly} when the
	 * caller has checked the rollup holds every metric, that returns a row per bucket and group with a column per
	 * metric, ranked by the first metric and cut to {@code maxGroups} groups when grouped.
	 */
	private CompiledQuery compileMultiSeries(List<String> groupBy, List<TableColumns.Column> metrics, String scopeFilter,
		List<String> conditions, QueryWindow window, Map<String, Object> parameters, boolean fromRollup) {
		List<String> select = new ArrayList<>();
		List<String> groupAliases = new ArrayList<>();
		addBucketAndGroupColumns(select, groupAliases, groupBy, window, fromRollup);
		for (int index = 0; index < metrics.size(); index++) {
			TableColumns.Column metric = metrics.get(index);
			String reduced = fromRollup ? RollupSql.seriesMetric(metric.aggregation())
				: metric(metric.aggregation(), metric.property(), null);
			if (metric.aggregation() == Aggregation.RATE) {
				reduced = metric.per().scale(reduced, RatePer.bucketSeconds(QueryColumns.BUCKET, window.interval().seconds()));
			}
			select.add(reduced + " AS " + QueryColumns.metricAlias(index));
		}
		List<String> groupColumns = new ArrayList<>(groupAliases);
		groupColumns.addFirst(QueryColumns.BUCKET);
		List<String> where = new ArrayList<>();
		where.add(scopeFilter);
		where.add(fromRollup ? ROLLUP_TIME_RANGE : TIME_RANGE);
		where.addAll(conditions);
		String sql = "SELECT " + String.join(", ", select) + "\nFROM " + (fromRollup ? "events_hourly" : "events")
			+ "\nWHERE " + String.join(" AND ", where)
			+ "\nGROUP BY " + String.join(", ", groupColumns);
		sql = SeriesRanking.wrapMetrics(sql, groupAliases,
			metrics.stream().map(TableColumns.Column::aggregation).toList(), metrics.getFirst().aggregation().summedAcrossBuckets(),
			queryProperties.maxGroups());
		return new CompiledQuery(sql, parameters, window.fromMillis(), window.toMillis(), window.interval(), null, groupBy,
			fromRollup, Map.of(), metrics.stream().map(TableColumns.Column::key).toList(),
			metrics.stream().map(TableColumns.Column::aggregation).toList(), 0, QuerySource.EVENTS, false, window.previous());
	}

	/**
	 * Compiles the table form of a query: one row per group over the whole range, sorted and cut to the limit in
	 * ClickHouse. The inner row cap applies as for two-stage queries.
	 *
	 * @param wholeHours the whole hours of the range that {@code events_hourly} answers, with the part hours at either
	 *                   end read from {@code events}; {@code null} reads {@code events} for the whole range
	 */
	private CompiledQuery compileTable(QueryRequest request, List<String> groupBy, TableColumns.TablePlan plan,
		String scopeFilter, List<String> conditions, String cohortWhere, String actorKind, QueryWindow window,
		Map<String, Object> parameters, RollupSql.WholeHours wholeHours) {
		List<TableColumns.Column> metrics = plan.columns();
		int limit = plan.limit();
		parameters.put("limit", limit);
		List<String> select = new ArrayList<>();
		List<String> groupAliases = new ArrayList<>();
		for (int index = 0; index < groupBy.size(); index++) {
			groupAliases.add(QueryColumns.groupAlias(index));
			select.add(wholeHours == null ? textExpression(groupBy.get(index), "group_by") + " AS " + QueryColumns.groupAlias(index)
				: QueryColumns.groupAlias(index));
		}
		boolean needsCohortSize = false;
		QueryWindow previous = window.previous();
		if (previous != null) {
			parameters.put("periodFrom", window.fromMillis());
		}
		for (int index = 0; index < metrics.size(); index++) {
			TableColumns.Column metric = metrics.get(index);
			needsCohortSize |= metric.aggregation() == Aggregation.SHARE_OF_COHORT;
			if (previous != null && metric.aggregation() == Aggregation.SHARE_OF_COHORT) {
				throw invalid("previous_period cannot be used with share_of_cohort");
			}
			String reduced = wholeHours != null ? RollupSql.tableMetric(metric.aggregation())
				: metric(metric.aggregation(), metric.property(), null, previous == null ? null : CURRENT_PERIOD);
			if (metric.aggregation() == Aggregation.RATE) {
				reduced = metric.per().scale(reduced, RatePer.windowSeconds(window.fromMillis(), window.toMillis()));
			}
			select.add(reduced + " AS " + QueryColumns.metricAlias(index));
			if (previous != null) {
				String before = metric(metric.aggregation(), metric.property(), null, PREVIOUS_PERIOD);
				if (metric.aggregation() == Aggregation.RATE) {
					before = metric.per().scale(before, RatePer.windowSeconds(previous.fromMillis(), previous.toMillis()));
				}
				select.add(before + " AS " + QueryColumns.previousAlias(index));
			}
		}
		if (!groupBy.isEmpty()) {
			select.add("toInt64(count() OVER ()) AS " + QueryColumns.TOTAL_ROWS);
		}

		String orderBy = tableColumns.order(request, metrics, groupBy);

		List<String> where = new ArrayList<>();
		where.add(scopeFilter);
		where.add(TIME_RANGE);
		where.addAll(conditions);
		StringBuilder sql = new StringBuilder();
		if (needsCohortSize) {
			String cohortSizeScope = PROJECT_ONLY_FILTER + " AND " + TIME_RANGE
				+ (actorKind == null ? "" : " AND " + ACTOR_KIND_FILTER);
			sql.append("WITH (SELECT ")
				.append(cohortWhere == null ? "uniqExactIf(" + ACTOR_TUPLE + ", actor_id != '') FROM events WHERE "
					+ cohortSizeScope : "uniqExact(" + ACTOR_TUPLE + ") FROM events WHERE " + cohortWhere)
				.append(") AS ").append(COHORT_SIZE).append('\n');
		}
		sql.append("SELECT ").append(String.join(", ", select)).append("\nFROM ");
		if (wholeHours == null) {
			sql.append("events\nWHERE ").append(String.join(" AND ", where));
		} else {
			parameters.put(RollupSql.ROLLUP_FROM, wholeHours.fromMillis());
			parameters.put(RollupSql.ROLLUP_TO, wholeHours.toMillis());
			sql.append(RollupSql.tableSource(metrics.stream().map(TableColumns.Column::aggregation).toList(),
				!groupBy.isEmpty(), scopeFilter, conditions, window, wholeHours));
		}
		if (!groupBy.isEmpty()) {
			sql.append("\nGROUP BY ").append(String.join(", ", groupAliases));
		}
		sql.append("\nORDER BY ").append(orderBy).append("\nLIMIT {limit:UInt32}");
		List<String> metricKeys = metrics.stream().map(TableColumns.Column::key).toList();
		return new CompiledQuery(sql.toString(), parameters, window.fromMillis(), window.toMillis(), null, null, groupBy,
			wholeHours != null, innerRowSettings(), metricKeys, metrics.stream().map(TableColumns.Column::aggregation).toList(),
			limit, QuerySource.EVENTS, false, window.previous());
	}

	/**
	 * Builds the condition of a cohort: its event in the query's time range, from an identified actor, meeting its
	 * filters. The cohort parameters are named {@code cohortEventName} and {@code cohortFilter0}, ....
	 */
	private String compileCohortWhere(QueryCohort cohort, List<QueryFilter> cohortFilters, String actorKind,
		Map<String, Object> parameters) {
		if (cohort.eventName() == null) {
			throw invalid("cohort.event_name is required");
		}
		parameters.put("cohortEventName", requireEventName(cohort.eventName()));
		List<String> where = new ArrayList<>();
		where.add("project_id = {projectId:UUID} AND event_name = {cohortEventName:String}");
		where.add(TIME_RANGE);
		where.add("actor_id != ''");
		if (actorKind != null) {
			where.add(ACTOR_KIND_FILTER);
		}
		for (int index = 0; index < cohortFilters.size(); index++) {
			QueryFilter filter = cohortFilters.get(index);
			if (filter != null && EVENT_FIELD.equals(filter.property())) {
				throw invalid("cohort.filters cannot use event_name; the cohort has its own event_name");
			}
			where.add(compileFilter(filter, "cohortFilter" + index, parameters));
		}
		return String.join(" AND ", where);
	}

	/**
	 * Checks the kind a query names. The kind's syntax is checked here; whether the project enables it is checked by the
	 * caller, because that needs the database.
	 *
	 * @param actorKind the kind from the request, or {@code null}
	 * @return the kind, or {@code null} when the request names none
	 * @throws ApiException 400 {@code invalid_query} when the kind is not a well-formed kind name
	 */
	private static String requireActorKind(String actorKind) {
		if (actorKind == null) {
			return null;
		}
		if (!Identifier.isWellFormed(actorKind)) {
			throw invalid("actor_kind must be lowercase letters, digits and underscores, starting with a letter, at most 32 characters");
		}
		return actorKind;
	}

	/**
	 * Tells whether a query names {@code actor_id} explicitly, in a group, a property, a filter or a cohort filter, so
	 * that the kind decides which actor is meant. Unique actors, cohorts and shares read every actor as a pair and need
	 * no kind.
	 *
	 * @param request  the query
	 * @param groupBy  the validated group fields of the query
	 * @param filters  the filters of the query
	 * @param cohortFilters the filters of the cohort
	 * @param metrics  the columns of a table or series query, empty for a single metric
	 * @return whether {@code actor_id} appears where the kind is needed
	 */
	private static boolean referencesActorId(QueryRequest request, List<String> groupBy, List<QueryFilter> filters,
		List<QueryFilter> cohortFilters, List<TableColumns.Column> metrics) {
		QueryInner inner = request.inner();
		boolean innerReferences = inner != null && (ACTOR_FIELD.equals(inner.property())
			|| inner.groupBy() != null && inner.groupBy().contains(ACTOR_FIELD));
		return groupBy.contains(ACTOR_FIELD) || ACTOR_FIELD.equals(request.property()) || innerReferences
			|| filtersOn(filters) || filtersOn(cohortFilters)
			|| metrics.stream().anyMatch((metric) -> ACTOR_FIELD.equals(metric.property()));
	}

	private static boolean filtersOn(List<QueryFilter> filters) {
		return filters.stream().anyMatch((filter) -> filter != null && ACTOR_FIELD.equals(filter.property()));
	}

	private static String scopeFilter(String eventName) {
		return eventName == null ? PROJECT_ONLY_FILTER : PROJECT_FILTER;
	}

	/**
	 * Picks the event scope: the {@code event_name} field, or the filters on {@code event_name}, never both and never
	 * neither.
	 *
	 * @param eventName the exact event name from the request, or {@code null}
	 * @param filters   the request filters
	 * @return the exact event name, or {@code null} when the filters choose the events
	 */
	private String resolveEventName(String eventName, List<QueryFilter> filters) {
		boolean filtered = filters.stream().anyMatch((filter) -> filter != null && EVENT_FIELD.equals(filter.property()));
		if (eventName != null && filtered) {
			throw invalid("Use either event_name or a filter on event_name, not both");
		}
		if (eventName == null && !filtered) {
			throw invalid("event_name or a filter on event_name is required");
		}
		return eventName == null ? null : requireEventName(eventName);
	}

	private List<String> requireFields(List<String> fields, String fieldName) {
		List<String> result = fields == null ? List.of() : fields;
		if (result.size() > queryProperties.maxGroupBy()) {
			throw invalid(fieldName + " can have at most " + queryProperties.maxGroupBy() + " fields");
		}
		if (new HashSet<>(result).size() != result.size()) {
			throw invalid(fieldName + " has a repeated field");
		}
		for (String field : result) {
			textExpression(field, fieldName);
		}
		return result;
	}

	private void requireProperty(Aggregation aggregation, String property, String fieldName) {
		if (property != null) {
			if (!aggregation.acceptsProperty()) {
				throw invalid(fieldName + " can only be used with " + Aggregation.propertyAcceptors());
			}
			requireKey(property, fieldName);
		} else if (aggregation == Aggregation.UNIQUE) {
			throw invalid("unique needs a property; use unique_actors to count actors");
		}
	}

	/**
	 * Compiles the live lookup behind property value suggestions: the values a property had on recent events, most
	 * frequent first.
	 *
	 * @param projectId the project from the access check
	 * @param key       the property name, or {@code actor_id}
	 * @param eventName only look at this event; {@code null} for all events
	 * @param prefix    only values starting with this text, ignoring case; {@code null} or empty for any
	 * @param limit     most values to return
	 * @param since     only look at events from this moment on
	 * @param until     only look at events before this moment, which keeps events stamped in the future out
	 * @param actorKind the kind the values belong to; {@code null} for all kinds, and required when the key is
	 *                  {@code actor_id}, since an id is only unique within its kind
	 * @return the SQL and its parameters; each row has {@code suggestion} and {@code occurrences}
	 * @throws ApiException 400 {@code invalid_query} when the key, event name, prefix, limit or kind is not acceptable
	 */
	public CompiledSuggestions compileValueSuggestions(UUID projectId, String key, String eventName, String prefix,
		int limit, Instant since, Instant until, String actorKind) {
		String expression = textExpression(key, "key");
		String kind = requireActorKind(actorKind);
		if (ACTOR_FIELD.equals(key) && kind == null) {
			throw invalid("actor_kind is required to suggest actor_id values");
		}
		if (limit < 1 || limit > queryProperties.suggestionMaxLimit()) {
			throw invalid("limit must be between 1 and " + queryProperties.suggestionMaxLimit());
		}
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("from", QueryWindows.ceilMillis(since));
		parameters.put("to", QueryWindows.ceilMillis(until));
		parameters.put("limit", limit);
		List<String> conditions = new ArrayList<>();
		conditions.add("project_id = {projectId:UUID}");
		conditions.add(TIME_RANGE);
		if (kind != null) {
			parameters.put("actorKind", kind);
			conditions.add(ACTOR_KIND_FILTER);
		}
		if (eventName != null) {
			parameters.put("eventName", requireEventName(eventName));
			conditions.add("event_name = {eventName:String}");
		}
		conditions.add(expression + " != ''");
		if (prefix != null && !prefix.isEmpty()) {
			if (prefix.length() > queryProperties.maxSuggestionPrefixLength()) {
				throw invalid("prefix can be at most " + queryProperties.maxSuggestionPrefixLength() + " characters");
			}
			parameters.put("prefix", prefix);
			conditions.add("startsWith(lowerUTF8(" + expression + "), lowerUTF8({prefix:String}))");
		}
		String sql = "SELECT " + expression + " AS " + QueryColumns.SUGGESTION
			+ ", toInt64(count()) AS " + QueryColumns.OCCURRENCES + "\n"
			+ "FROM events\n"
			+ "WHERE " + String.join(" AND ", conditions) + "\n"
			+ "GROUP BY " + QueryColumns.SUGGESTION + "\n"
			+ "ORDER BY " + QueryColumns.OCCURRENCES + " DESC, " + QueryColumns.SUGGESTION + " ASC\n"
			+ "LIMIT {limit:UInt32}";
		return new CompiledSuggestions(sql, parameters);
	}

	/**
	 * Decides whether {@code events_hourly} can answer the shape of a query. The rollup holds one row per project, event
	 * name and hour (see {@link RollupSql}), so it can answer when every reduction is expressible over what it stores, no
	 * cohort or two-stage reduction is involved, and only {@code event_name} is grouped or filtered by. Anything that
	 * needs a property, an actor or an actor kind reads the raw table: the rollup has no actor columns, so it cannot tell
	 * kinds apart. Whether the range suits the rollup is decided separately, by {@link #bucketsFromRollup} for a series and
	 * by {@link RollupSql#wholeHours} for a table.
	 */
	private static boolean rollupShape(List<TableColumns.Column> columns, Aggregation aggregation, String property, Stage inner,
		List<String> groupBy, List<QueryFilter> filters, QueryCohort cohort, String actorKind, String serverScope) {
		boolean readable = columns.isEmpty() ? RollupSql.canReduce(aggregation, property)
			: columns.stream().allMatch((column) -> RollupSql.canReduce(column.aggregation(), column.property()));
		return inner == null && cohort == null && actorKind == null && serverScope == null && readable
			&& groupBy.stream().allMatch(EVENT_FIELD::equals)
			&& filters.stream().allMatch((filter) -> EVENT_FIELD.equals(filter.property()));
	}

	/**
	 * Tells whether the buckets of a series are whole hours the rollup holds completely: a bucket of an hour or more is
	 * aligned to the hour, and a window that reaches back to the hour retention is cutting through is read from the raw
	 * table, because the rollup drops that hour whole while its newer events are still stored.
	 */
	private static boolean bucketsFromRollup(QueryWindow window, long rollupCompleteFromMillis) {
		return window.readFromMillis() >= rollupCompleteFromMillis
			&& window.interval().seconds() >= QueryInterval.ONE_HOUR.seconds();
	}

	/**
	 * The first instant from which every hour of the rollup is complete: the first whole hour that starts after the
	 * retention cut-off, since the hour holding the cut-off has lost its older events from the raw table and, in the
	 * rollup, is dropped whole.
	 *
	 * @param retentionDays the project's retention, or {@code null} when unknown
	 * @return epoch milliseconds, or the lowest value when every window qualifies
	 */
	private long rollupCompleteFromMillis(Integer retentionDays) {
		if (retentionDays == null) {
			return Long.MIN_VALUE;
		}
		long hourMillis = Duration.ofHours(1).toMillis();
		long cutoff = clock.instant().minus(Duration.ofDays(retentionDays)).toEpochMilli();
		return Math.ceilDiv(cutoff, hourMillis) * hourMillis;
	}

	/**
	 * Builds the metric over the events of one bucket and group. A sum of a property is NULL (a gap) when no event in
	 * the group has a number for it, like the average, minimum and maximum; the sum of the event value and of an inner
	 * result stays 0. Percentiles are exact so the same data always gives the same number: {@code quantileExactInclusive} keeps
	 * every value of the group and interpolates like the sampling {@code quantile} did, which gave different answers
	 * between runs.
	 *
	 * @param aggregation     the aggregation
	 * @param property        the aggregated property, or {@code null} for the event value
	 * @param valueExpression what to reduce when the aggregation reads a number; {@code null} for the event value or
	 *                        property
	 */
	private String metric(Aggregation aggregation, String property, String valueExpression) {
		return metric(aggregation, property, valueExpression, null);
	}

	/**
	 * Builds the metric over only the events that meet {@code condition}, with the {@code -If} form of each aggregate
	 * function: the result is the one the plain metric gives over a table holding just those events, so one scan can
	 * answer several periods.
	 *
	 * @param condition the condition an event must meet to be reduced; {@code null} reduces every event
	 */
	private String metric(Aggregation aggregation, String property, String valueExpression, String condition) {
		String value = valueExpression != null ? valueExpression : property == null ? "value" : numericExpression(property);
		String actorPresent = condition == null ? "actor_id != ''" : "actor_id != '' AND " + condition;
		return switch (aggregation) {
			case COUNT -> "toInt64(" + aggregate("count", condition, "") + ")";
			case RATE -> aggregate("count", condition, "");
			case SUM -> property != null && valueExpression == null ? aggregate("sum", condition, value)
				: "ifNull(" + aggregate("sum", condition, value) + ", 0)";
			case AVG -> aggregate("avg", condition, value);
			case MIN -> aggregate("min", condition, value);
			case MAX -> aggregate("max", condition, value);
			case UNIQUE_ACTORS -> "toInt64(uniqCombinedIf(" + ACTOR_TUPLE + ", " + actorPresent + "))";
			case UNIQUE -> {
				String text = textExpression(property, "property");
				yield "toInt64(uniqCombinedIf(" + text + ", " + text + " != ''"
					+ (condition == null ? "" : " AND " + condition) + "))";
			}
			case LATEST -> "argMaxIf(" + value + ", (timestamp, received_at, cityHash64(toString(" + value + "))), isNotNull("
				+ value + ")" + (condition == null ? "" : " AND " + condition) + ")";
			case EARLIEST -> "argMinIf(" + value + ", (timestamp, received_at, cityHash64(toString(" + value + "))), isNotNull("
				+ value + ")" + (condition == null ? "" : " AND " + condition) + ")";
			case FIRST_SEEN -> "if(" + aggregate("count", condition, "") + " = 0, NULL, toUnixTimestamp64Milli("
				+ aggregate("min", condition, "timestamp") + "))";
			case LAST_SEEN -> "if(" + aggregate("count", condition, "") + " = 0, NULL, toUnixTimestamp64Milli("
				+ aggregate("max", condition, "timestamp") + "))";
			case SHARE_OF_COHORT -> "if(" + COHORT_SIZE + " = 0, NULL, 100 * uniqExactIf(" + ACTOR_TUPLE + ", actor_id != '') / "
				+ COHORT_SIZE + ")";
			case P50, P90, P95, P99 -> condition == null
				? "quantilesExactInclusive(" + Aggregation.PERCENTILE_LEVELS + ")(" + value + ")[" + aggregation.percentileRank() + "]"
				: "quantilesExactInclusiveIf(" + Aggregation.PERCENTILE_LEVELS + ")(" + value + ", " + condition + ")["
					+ aggregation.percentileRank() + "]";
		};
	}

	private static String aggregate(String function, String condition, String arguments) {
		if (condition == null) {
			return function + "(" + arguments + ")";
		}
		return function + "If(" + (arguments.isEmpty() ? "" : arguments + ", ") + condition + ")";
	}

	/**
	 * Builds a time series query. The table is read once: one aggregation by bucket and group, which a grouped query
	 * then ranks by the plotted metric and cuts to {@code maxGroups} groups (ties by group). A group's rank is the sum
	 * of its buckets for a {@link Aggregation#summedAcrossBuckets()} metric and its highest bucket otherwise, because the other
	 * metrics (averages, uniques, percentiles) cannot be added up. The total number of groups is returned with every
	 * row so the caller can tell the series were cut.
	 *
	 * @param aggregation the aggregation over the events of one bucket, or, with {@code inner}, the one that combines
	 *                    the inner results
	 * @param ratePer the time unit a {@code rate} is scaled to; {@code null} for any other aggregation
	 * @param valueProperty the property read as the value, or {@code null} for the event value
	 * @param groupBy the fields each series is split by; empty for a single series
	 * @param inner the first stage of a two-stage query, or {@code null} for one stage
	 * @param scopeFilter the project and event condition every row must meet
	 * @param conditions the compiled filters, added to the scope
	 * @param window the resolved range and bucket width
	 * @param fromRollup read {@code events_hourly} instead of {@code events}; the caller has checked
	 *                   {@link #rollupShape}
	 */
	private String seriesSql(Aggregation aggregation, RatePer ratePer, String valueProperty, List<String> groupBy, Stage inner,
		String scopeFilter, List<String> conditions, QueryWindow window, boolean fromRollup) {
		boolean grouped = !groupBy.isEmpty();
		List<String> where = new ArrayList<>();
		where.add(scopeFilter);
		where.add(fromRollup ? ROLLUP_TIME_RANGE : TIME_RANGE);
		where.addAll(conditions);

		List<String> select = new ArrayList<>();
		List<String> groupAliases = new ArrayList<>();
		addBucketAndGroupColumns(select, groupAliases, groupBy, window, fromRollup);
		List<String> innerAliases = new ArrayList<>();
		if (inner == null) {
			String reduced = fromRollup ? RollupSql.seriesMetric(aggregation) : metric(aggregation, valueProperty, null);
			if (aggregation == Aggregation.RATE) {
				reduced = ratePer.scale(reduced, RatePer.bucketSeconds(QueryColumns.BUCKET, window.interval().seconds()));
			}
			select.add(reduced + " AS " + QueryColumns.METRIC);
		} else {
			for (int index = 0; index < inner.groupBy().size(); index++) {
				innerAliases.add("inner" + index);
				select.add(textExpression(inner.groupBy().get(index), "inner.group_by") + " AS inner" + index);
			}
			select.add(metric(inner.aggregation(), inner.property(), null) + " AS " + INNER_METRIC_COLUMN);
		}

		List<String> groupColumns = new ArrayList<>(groupAliases);
		groupColumns.addFirst(QueryColumns.BUCKET);
		List<String> stageGroupColumns = new ArrayList<>(groupColumns);
		stageGroupColumns.addAll(innerAliases);
		String sql = "SELECT " + String.join(", ", select) + "\nFROM " + (fromRollup ? "events_hourly" : "events")
			+ "\nWHERE " + String.join(" AND ", where) + "\nGROUP BY " + String.join(", ", stageGroupColumns);
		if (inner != null) {
			sql = "SELECT " + String.join(", ", groupColumns) + ", " + metric(aggregation, null, INNER_METRIC_COLUMN) + " AS "
				+ QueryColumns.METRIC + "\nFROM (\n" + sql + "\n)\nGROUP BY " + String.join(", ", groupColumns);
		}
		boolean additive = aggregation.summedAcrossBuckets() && inner == null;
		return SeriesRanking.wrap(sql, groupAliases, additive, queryProperties.maxGroups());
	}

	private String compileFilter(QueryFilter filter, String name, Map<String, Object> parameters) {
		return filterSql.compile(filter, name, parameters, (field) -> textExpression(field, "property"),
			this::numericFieldExpression);
	}

	/**
	 * Compiles the server scope: the events that carry the server's ID, OR the events whose {@code to_server} names one
	 * of the server's alternate names. The two branches are the only OR in a query and stay inside this one condition.
	 *
	 * @param projectId   the project the query runs in
	 * @param serverScope the server ID from the request
	 * @param parameters  receives the parameters of both branches
	 * @return the parenthesised condition
	 * @throws ApiException 400 {@code invalid_query} when the ID is not a UUID or not a server of the project
	 */
	private String compileServerScope(UUID projectId, String serverScope, Map<String, Object> parameters) {
		ServerScope scope = ServerScope.resolve(serverScopeResolver, projectId, serverScope);
		List<String> branches = new ArrayList<>();
		branches.add(compileFilter(new QueryFilter(ServerScope.SERVER_PROPERTY, "eq", scope.serverId().toString()),
			"serverScope", parameters));
		if (!scope.alternateNames().isEmpty()) {
			branches.add(compileFilter(new QueryFilter(ServerScope.SERVER_NAME_PROPERTY, "in", scope.alternateNames()),
				"serverScopeName", parameters));
		}
		return "(" + String.join(" OR ", branches) + ")";
	}

	/**
	 * Adds the bucket column and one column per group to a series select list, recording each group's alias.
	 *
	 * @param select       the select list to append to
	 * @param groupAliases the group aliases to append to, in the order of {@code groupBy}
	 */
	private void addBucketAndGroupColumns(List<String> select, List<String> groupAliases, List<String> groupBy,
		QueryWindow window, boolean fromRollup) {
		select.add(QueryColumns.bucketExpression(fromRollup ? "toUnixTimestamp(hour)" : "toUnixTimestamp(timestamp)",
			window.interval().seconds()) + " AS " + QueryColumns.BUCKET);
		for (int index = 0; index < groupBy.size(); index++) {
			groupAliases.add(QueryColumns.groupAlias(index));
			select.add(textExpression(groupBy.get(index), "group_by") + " AS " + QueryColumns.groupAlias(index));
		}
	}

	/**
	 * Builds the expression that reads a field as text. A missing property reads as the empty string and values of
	 * mixed types compare by their text.
	 *
	 * @param field     {@code actor_id}, {@code event_name} or a property name
	 * @param fieldName the request field the value came from, for the error message
	 */
	private String textExpression(String field, String fieldName) {
		if (ACTOR_FIELD.equals(field) || EVENT_FIELD.equals(field)) {
			return field;
		}
		return "toString(properties." + ClickHouseSql.quoteIdentifier(requireKey(field, fieldName)) + ")";
	}

	private String numericFieldExpression(String field) {
		if (ACTOR_FIELD.equals(field)) {
			return "accurateCastOrNull(actor_id, 'Float64')";
		}
		if (EVENT_FIELD.equals(field)) {
			throw invalid("gt and lt do not apply to event_name");
		}
		return numericExpression(requireKey(field, "property"));
	}

	/**
	 * Builds the expression that reads a property as a number. Values that are not numbers (booleans read as 1 and
	 * 0) become NULL and are ignored by the aggregation.
	 *
	 * @param key a validated property name
	 */
	private String numericExpression(String key) {
		return "accurateCastOrNull(properties." + ClickHouseSql.quoteIdentifier(key) + ", 'Float64')";
	}

	private String requireKey(String key, String fieldName) {
		if (!PropertyKeys.isValid(key, ingestProperties.maxPropertyKeyLength())) {
			throw invalid(fieldName + " must be a property name: letters, digits and underscores, not starting with a digit, at most "
				+ ingestProperties.maxPropertyKeyLength() + " characters");
		}
		return key;
	}

	private String requireEventName(String eventName) {
		if (eventName.isBlank() || eventName.length() > ingestProperties.maxEventNameLength()) {
			throw invalid("event_name can be at most " + ingestProperties.maxEventNameLength()
				+ " characters");
		}
		return eventName;
	}

	private record Stage(Aggregation aggregation, String property, List<String> groupBy) {
	}

}
