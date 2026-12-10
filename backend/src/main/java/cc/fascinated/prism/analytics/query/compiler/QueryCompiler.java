package cc.fascinated.prism.analytics.query.compiler;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.validation.PropertyKeys;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryCohort;
import cc.fascinated.prism.analytics.query.dto.QueryFilter;
import cc.fascinated.prism.analytics.query.dto.QueryMetric;
import cc.fascinated.prism.analytics.query.dto.QueryOrder;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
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
 * Turns a structured query into parameterised SQL: ClickHouse for events and Postgres for {@code source: usage}. It is
 * the only place SQL is built, and it never puts a request value into the text: values travel as query parameters, and
 * the only request-derived text is a property key that passed {@link PropertyKeys} (letters, digits and underscores),
 * quoted as an identifier. The project id is a parameter the caller takes from the access check, never from the
 * request.
 *
 * <p>A query is answered from {@code events_hourly} when the rollup has everything it needs; see
 * {@link #answerableFromRollup}. Buckets are whole: the range is rounded outward to bucket boundaries, so the rollup
 * and the raw table return the same numbers. Every query reads its table once: a grouped time series ranks the groups
 * from the same aggregation that draws the series.
 */
@Component
public class QueryCompiler {

	/** An envelope column that can be grouped, filtered and suggested on besides properties. */
	public static final String ACTOR_FIELD = "actor_id";

	/** The event name column; it can be grouped and filtered on, which makes it a reserved name for properties. */
	public static final String EVENT_FIELD = "event_name";

	private static final long USAGE_DAY_SECONDS = QueryInterval.ONE_DAY.seconds();
	private static final String BUCKET_COLUMN = "bucket";
	private static final String METRIC_COLUMN = "metric";
	private static final String INNER_METRIC_COLUMN = "inner_metric";
	private static final Set<Aggregation> OUTER_AGGREGATIONS = EnumSet.of(Aggregation.COUNT, Aggregation.SUM,
		Aggregation.AVG, Aggregation.MIN, Aggregation.MAX, Aggregation.P50, Aggregation.P95, Aggregation.P99);
	private static final Pattern METRIC_KEY = Pattern.compile("^[a-z][a-z0-9_]{0,31}$");
	private static final int MAX_METRICS = 8;
	private static final String COHORT_SIZE = "cohort_size";
	private static final String RANK_COLUMN = "rank_value";
	private static final String TOTAL_GROUPS_COLUMN = "total_groups";
	private static final String POINTS_COLUMN = "points";
	private static final String ROLLUP_TIME_RANGE = "hour >= toDateTime({from:Int64}, 'UTC') AND hour < toDateTime({to:Int64}, 'UTC')";
	private static final String TIME_RANGE = "timestamp >= toDateTime({from:Int64}, 'UTC') AND timestamp < toDateTime({to:Int64}, 'UTC')";
	private static final String TOTAL_ROWS_COLUMN = "total_rows";
	private static final String PROJECT_ONLY_FILTER = "project_id = {projectId:UUID}";
	private static final String PROJECT_FILTER = "project_id = {projectId:UUID} AND event_name = {eventName:String}";

	private final QueryProperties queryProperties;
	private final IngestProperties ingestProperties;

	public QueryCompiler(QueryProperties queryProperties, IngestProperties ingestProperties) {
		this.queryProperties = queryProperties;
		this.ingestProperties = ingestProperties;
	}

	/**
	 * Validates a query and compiles it.
	 *
	 * @param projectId the project from the access check; every row read is scoped to it
	 * @param request   the query from the caller
	 * @return the SQL, its parameters and the shape of its result
	 * @throws ApiException 400 {@code invalid_query} when any part of the query is not acceptable
	 */
	public CompiledQuery compile(UUID projectId, QueryRequest request) {
		QuerySource source = request.source() == null ? QuerySource.EVENTS
			: WireNamed.parse(QuerySource.class, request.source(), "source");
		if (source == QuerySource.USAGE) {
			return compileUsage(projectId, request);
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
		boolean table = request.metrics() != null;
		List<String> groupBy = requireFields(request.groupBy(), "group_by");
		List<Metric> metrics = table ? requireTableFields(request, groupBy) : List.of();
		Aggregation aggregation = null;
		Stage inner = null;
		RatePer ratePer = null;
		if (!table) {
			if (request.orderBy() != null || request.limit() != null) {
				throw invalid("order_by and limit need metrics");
			}
			if (request.aggregation() == null) {
				throw invalid("aggregation or metrics is required");
			}
			aggregation = WireNamed.parse(Aggregation.class, request.aggregation(), "aggregation");
			rejectShareOfCohort(aggregation, "aggregation");
			ratePer = requirePer(aggregation, request.per(), "per");
			if (request.inner() != null) {
				if (!OUTER_AGGREGATIONS.contains(aggregation)) {
					throw invalid("with inner, aggregation must be one of: count, sum, avg, min, max, p50, p95, p99");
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
		Window window = resolveWindow(request, table);

		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId.toString());
		if (eventName != null) {
			parameters.put("eventName", eventName);
		}
		parameters.put("from", window.fromEpoch());
		parameters.put("to", window.toEpoch());
		List<String> conditions = new ArrayList<>();
		for (int index = 0; index < filters.size(); index++) {
			conditions.add(compileFilter(filters.get(index), "filter" + index, parameters));
		}
		String cohortWhere = cohort == null ? null : compileCohortWhere(cohort, cohortFilters, parameters);
		if (cohortWhere != null) {
			conditions.add("actor_id IN (SELECT actor_id FROM events WHERE " + cohortWhere + " GROUP BY actor_id)");
		}

		if (table) {
			return compileTable(request, groupBy, metrics, scopeFilter(eventName), conditions, cohortWhere, window,
				parameters);
		}
		boolean fromRollup = answerableFromRollup(aggregation, inner, request.property(), groupBy, filters, cohort, window);
		String sql = seriesSql(aggregation, ratePer, request.property(), groupBy, inner, scopeFilter(eventName), conditions,
			window, fromRollup);
		Map<String, String> serverSettings = inner == null ? Map.of() : innerRowSettings();
		return new CompiledQuery(sql, parameters, window.fromEpoch(), window.toEpoch(), window.interval(), aggregation,
			groupBy, fromRollup, serverSettings, List.of(), 0, QuerySource.EVENTS);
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
			List<Metric> metrics = requireTableFields(request, List.of());
			for (int index = 0; index < metrics.size(); index++) {
				String field = "metrics[" + index + "]";
				requireUsageSum(metrics.get(index).aggregation(), field + ".aggregation");
				counters.add(WireNamed.parse(UsageMetric.class, metrics.get(index).property(), field + ".property"));
			}
			metricKeys = metrics.stream().map(Metric::key).toList();
		} else {
			if (request.aggregation() == null) {
				throw invalid("aggregation or metrics is required");
			}
			aggregation = WireNamed.parse(Aggregation.class, request.aggregation(), "aggregation");
			requireUsageSum(aggregation, "aggregation");
			counters.add(WireNamed.parse(UsageMetric.class, request.property(), "property"));
		}
		Window window = resolveUsageWindow(request);
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId);
		parameters.put("fromDay", LocalDate.ofEpochDay(window.fromEpoch() / USAGE_DAY_SECONDS));
		parameters.put("toDay", LocalDate.ofEpochDay(window.toEpoch() / USAGE_DAY_SECONDS));
		String where = "FROM project_usage WHERE project_id = :projectId AND day >= :fromDay AND day < :toDay";
		String sql;
		if (table) {
			List<String> select = new ArrayList<>();
			for (int index = 0; index < counters.size(); index++) {
				select.add("COALESCE(SUM(" + counters.get(index).wireName() + "), 0) AS m" + index);
			}
			sql = "SELECT " + String.join(", ", select) + "\n" + where;
		} else {
			sql = "SELECT (day - DATE '1970-01-01')::bigint * " + USAGE_DAY_SECONDS + " AS " + BUCKET_COLUMN
				+ ", COALESCE(SUM(" + counters.getFirst().wireName() + "), 0) AS " + METRIC_COLUMN + "\n" + where
				+ "\nGROUP BY day\nORDER BY day";
		}
		return new CompiledQuery(sql, parameters, window.fromEpoch(), window.toEpoch(),
			table ? null : QueryInterval.ONE_DAY, aggregation, List.of(), false, Map.of(), metricKeys, 0,
			QuerySource.USAGE);
	}

	private static void rejectForUsage(QueryRequest request) {
		String unsupported = request.per() != null ? "per"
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

	/**
	 * Resolves the range of a usage query to the UTC days that start inside it, so a range of 30 days covers 30 days and
	 * the previous period of the same length never shares a day with it. A range inside one day takes that day. Usage is
	 * stored per day, so a requested interval must be {@code 1d} or {@code auto}; the same range and bucket limits as
	 * event queries apply.
	 */
	private Window resolveUsageWindow(QueryRequest request) {
		Instant from = parseInstant(request.from(), "from");
		Instant to = parseInstant(request.to(), "to");
		checkRange(from, to);
		if (request.interval() != null) {
			QueryInterval requested = WireNamed.parse(QueryInterval.class, request.interval(), "interval");
			if (requested != QueryInterval.AUTO && requested.seconds() < QueryInterval.ONE_DAY.seconds()) {
				throw invalid("interval must be 1d or longer for source usage");
			}
		}
		long toSeconds = to.getEpochSecond() + (to.getNano() > 0 ? 1 : 0);
		long fromEpoch = Math.ceilDiv(from.getEpochSecond(), USAGE_DAY_SECONDS) * USAGE_DAY_SECONDS;
		long toEpoch = Math.ceilDiv(toSeconds, USAGE_DAY_SECONDS) * USAGE_DAY_SECONDS;
		if (fromEpoch >= toEpoch) {
			fromEpoch = Math.floorDiv(from.getEpochSecond(), USAGE_DAY_SECONDS) * USAGE_DAY_SECONDS;
			toEpoch = fromEpoch + USAGE_DAY_SECONDS;
		}
		if ((toEpoch - fromEpoch) / USAGE_DAY_SECONDS > queryProperties.maxBuckets()) {
			throw invalid("The query would return more than " + queryProperties.maxBuckets()
				+ " points. Use a longer interval or a shorter time range");
		}
		return new Window(fromEpoch, toEpoch, QueryInterval.ONE_DAY);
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
	 * Checks the parts of a request that only a table query has.
	 *
	 * @param request the request, whose {@code metrics} is present
	 * @param groupBy the validated group-by fields
	 * @return the validated metrics in request order
	 */
	private List<Metric> requireTableFields(QueryRequest request, List<String> groupBy) {
		if (request.aggregation() != null || request.property() != null) {
			throw invalid("aggregation and property cannot be used with metrics; give each column its own aggregation");
		}
		if (request.inner() != null) {
			throw invalid("inner cannot be used with metrics");
		}
		if (request.interval() != null) {
			throw invalid("interval cannot be used with metrics; a table has one row per group");
		}
		if (request.minInterval() != null) {
			throw invalid("min_interval cannot be used with metrics; a table has one row per group");
		}
		if (request.per() != null) {
			throw invalid("per cannot be used with metrics; give each rate metric its own per");
		}
		List<QueryMetric> requested = request.metrics();
		if (requested.isEmpty() || requested.size() > MAX_METRICS) {
			throw invalid("metrics needs 1 to " + MAX_METRICS + " entries");
		}
		List<Metric> metrics = new ArrayList<>();
		Set<String> keys = new HashSet<>();
		for (int index = 0; index < requested.size(); index++) {
			QueryMetric metric = requested.get(index);
			String field = "metrics[" + index + "]";
			if (metric == null) {
				throw invalid(field + " cannot be null");
			}
			if (metric.key() == null || !METRIC_KEY.matcher(metric.key()).matches()) {
				throw invalid(field + ".key must be lowercase letters, digits and underscores, starting with a letter, at most 32 characters");
			}
			if (!keys.add(metric.key())) {
				throw invalid(field + ".key " + metric.key() + " is used twice");
			}
			if (groupBy.contains(metric.key())) {
				throw invalid(field + ".key " + metric.key() + " is also a group_by field");
			}
			Aggregation aggregation = WireNamed.parse(Aggregation.class, metric.aggregation(), field + ".aggregation");
			requireProperty(aggregation, metric.property(), field + ".property");
			metrics.add(new Metric(metric.key(), aggregation, metric.property(),
				requirePer(aggregation, metric.per(), field + ".per")));
		}
		if (request.limit() != null && (request.limit() < 1 || request.limit() > queryProperties.maxGroups())) {
			throw invalid("limit must be between 1 and " + queryProperties.maxGroups());
		}
		return metrics;
	}

	/**
	 * Compiles the table form of a query: one row per group over the whole range, sorted and cut to the limit in
	 * ClickHouse. The inner row cap applies as for two-stage queries, and the rollup is never used.
	 */
	private CompiledQuery compileTable(QueryRequest request, List<String> groupBy, List<Metric> metrics,
		String scopeFilter, List<String> conditions, String cohortWhere, Window window,
		Map<String, Object> parameters) {
		int limit = request.limit() == null ? queryProperties.maxGroups() : request.limit();
		parameters.put("limit", limit);
		List<String> select = new ArrayList<>();
		List<String> groupAliases = new ArrayList<>();
		for (int index = 0; index < groupBy.size(); index++) {
			groupAliases.add("group" + index);
			select.add(textExpression(groupBy.get(index), "group_by") + " AS group" + index);
		}
		boolean needsCohortSize = false;
		for (int index = 0; index < metrics.size(); index++) {
			Metric metric = metrics.get(index);
			needsCohortSize |= metric.aggregation() == Aggregation.SHARE_OF_COHORT;
			String reduced = metric(metric.aggregation(), metric.property(), null);
			if (metric.aggregation() == Aggregation.RATE) {
				reduced = ratePerUnit(reduced, metric.per(), window.toEpoch() - window.fromEpoch());
			}
			select.add(reduced + " AS m" + index);
		}
		if (!groupBy.isEmpty()) {
			select.add("count() OVER () AS " + TOTAL_ROWS_COLUMN);
		}

		String orderColumn = "m0";
		String direction = SortDirection.DESC.sql();
		if (request.orderBy() != null) {
			QueryOrder order = request.orderBy();
			orderColumn = null;
			for (int index = 0; index < metrics.size(); index++) {
				if (metrics.get(index).key().equals(order.by())) {
					orderColumn = "m" + index;
				}
			}
			if (orderColumn == null && order.by() != null && groupBy.contains(order.by())) {
				orderColumn = "group" + groupBy.indexOf(order.by());
			}
			if (orderColumn == null) {
				throw invalid("order_by.by must be a metric key or a group_by field");
			}
			direction = WireNamed.parse(SortDirection.class, order.direction() == null ? "desc" : order.direction(),
				"order_by.direction").sql();
		}
		List<String> orderBy = new ArrayList<>();
		orderBy.add(orderColumn + " " + direction + " NULLS LAST");
		for (String alias : groupAliases) {
			if (!alias.equals(orderColumn)) {
				orderBy.add(alias);
			}
		}

		List<String> where = new ArrayList<>();
		where.add(scopeFilter);
		where.add(TIME_RANGE);
		where.addAll(conditions);
		StringBuilder sql = new StringBuilder();
		if (needsCohortSize) {
			sql.append("WITH (SELECT ")
				.append(cohortWhere == null ? "uniqExactIf(actor_id, actor_id != '') FROM events WHERE "
					+ PROJECT_ONLY_FILTER + " AND " + TIME_RANGE : "uniqExact(actor_id) FROM events WHERE " + cohortWhere)
				.append(") AS ").append(COHORT_SIZE).append('\n');
		}
		sql.append("SELECT ").append(String.join(", ", select)).append("\nFROM events\nWHERE ")
			.append(String.join(" AND ", where));
		if (!groupBy.isEmpty()) {
			sql.append("\nGROUP BY ").append(String.join(", ", groupAliases));
		}
		sql.append("\nORDER BY ").append(String.join(", ", orderBy)).append("\nLIMIT {limit:UInt32}");
		List<String> metricKeys = metrics.stream().map(Metric::key).toList();
		return new CompiledQuery(sql.toString(), parameters, window.fromEpoch(), window.toEpoch(), null, null, groupBy,
			false, innerRowSettings(), metricKeys, limit, QuerySource.EVENTS);
	}

	/**
	 * Builds the condition of a cohort: its event in the query's time range, from an identified actor, meeting its
	 * filters. The cohort parameters are named {@code cohortEventName} and {@code cohortFilter0}, ....
	 */
	private String compileCohortWhere(QueryCohort cohort, List<QueryFilter> cohortFilters,
		Map<String, Object> parameters) {
		if (cohort.eventName() == null) {
			throw invalid("cohort.event_name is required");
		}
		parameters.put("cohortEventName", requireEventName(cohort.eventName()));
		List<String> where = new ArrayList<>();
		where.add("project_id = {projectId:UUID} AND event_name = {cohortEventName:String}");
		where.add(TIME_RANGE);
		where.add("actor_id != ''");
		for (int index = 0; index < cohortFilters.size(); index++) {
			QueryFilter filter = cohortFilters.get(index);
			if (filter != null && EVENT_FIELD.equals(filter.property())) {
				throw invalid("cohort.filters cannot use event_name; the cohort has its own event_name");
			}
			where.add(compileFilter(filter, "cohortFilter" + index, parameters));
		}
		return String.join(" AND ", where);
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

	/**
	 * Checks {@code per}: it is required for a rate and meaningless for any other aggregation.
	 *
	 * @return the unit of a rate, or {@code null} for another aggregation
	 */
	private static RatePer requirePer(Aggregation aggregation, String per, String fieldName) {
		if (aggregation != Aggregation.RATE) {
			if (per != null) {
				throw invalid(fieldName + " can only be used with rate");
			}
			return null;
		}
		if (per == null) {
			throw invalid(fieldName + " is required for rate: 1s, 1m, 1h or 1d");
		}
		return WireNamed.parse(RatePer.class, per, fieldName);
	}

	/**
	 * Scales an event count to a rate: events per {@code per} when the count was taken over {@code windowSeconds}. The
	 * numbers are server-derived constants, never request text.
	 */
	private static String ratePerUnit(String countExpression, RatePer per, long windowSeconds) {
		return "(" + countExpression + " * " + per.seconds() + " / " + windowSeconds + ")";
	}

	private void requireProperty(Aggregation aggregation, String property, String fieldName) {
		if (property != null) {
			if (!aggregation.acceptsProperty()) {
				throw invalid(fieldName + " can only be used with sum, avg, min, max, latest, earliest, unique and percentiles");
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
	 * @return the SQL and its parameters; each row has {@code suggestion} and {@code occurrences}
	 * @throws ApiException 400 {@code invalid_query} when the key, event name, prefix or limit is not acceptable
	 */
	public CompiledSuggestions compileValueSuggestions(UUID projectId, String key, String eventName, String prefix,
		int limit, Instant since) {
		String expression = textExpression(key, "key");
		if (limit < 1 || limit > queryProperties.suggestionMaxLimit()) {
			throw invalid("limit must be between 1 and " + queryProperties.suggestionMaxLimit());
		}
		Map<String, Object> parameters = new LinkedHashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("from", since.getEpochSecond());
		parameters.put("limit", limit);
		List<String> conditions = new ArrayList<>();
		conditions.add("project_id = {projectId:UUID}");
		conditions.add("timestamp >= toDateTime({from:Int64}, 'UTC')");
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
		String sql = "SELECT " + expression + " AS suggestion, count() AS occurrences\n"
			+ "FROM events\n"
			+ "WHERE " + String.join(" AND ", conditions) + "\n"
			+ "GROUP BY suggestion\n"
			+ "ORDER BY occurrences DESC, suggestion ASC\n"
			+ "LIMIT {limit:UInt32}";
		return new CompiledSuggestions(sql, parameters);
	}

	/**
	 * Decides whether {@code events_hourly} can answer a time series query. The rollup holds one row per project, event
	 * name and hour with the event count, value count, sum, min and max, so it can answer when every part of the query
	 * is expressible over those: an aggregation it stores ({@link Aggregation#rollupCapable()}) on the event value, a
	 * bucket of at least an hour, no cohort or two-stage reduction, and only {@code event_name} to group or filter by.
	 * Anything that needs a property or actor falls through to the raw table.
	 */
	private static boolean answerableFromRollup(Aggregation aggregation, Stage inner, String property,
		List<String> groupBy, List<QueryFilter> filters, QueryCohort cohort, Window window) {
		return inner == null && cohort == null && property == null && aggregation.rollupCapable()
			&& window.interval().seconds() >= QueryInterval.ONE_HOUR.seconds()
			&& groupBy.stream().allMatch(EVENT_FIELD::equals)
			&& filters.stream().allMatch((filter) -> EVENT_FIELD.equals(filter.property()));
	}

	private static String rollupMetric(Aggregation aggregation) {
		return switch (aggregation) {
			case COUNT, RATE -> "sum(event_count)";
			case SUM -> "sum(value_sum)";
			case AVG -> "if(sum(value_count) = 0, NULL, sum(value_sum) / sum(value_count))";
			case MIN -> "min(value_min)";
			case MAX -> "max(value_max)";
			default -> throw new IllegalStateException("unsupported aggregation: " + aggregation);
		};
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
		String value = valueExpression != null ? valueExpression : property == null ? "value" : numericExpression(property);
		return switch (aggregation) {
			case COUNT, RATE -> "count()";
			case SUM -> property != null && valueExpression == null ? "sum(" + value + ")" : "ifNull(sum(" + value + "), 0)";
			case AVG -> "avg(" + value + ")";
			case MIN -> "min(" + value + ")";
			case MAX -> "max(" + value + ")";
			case UNIQUE_ACTORS -> "uniqCombinedIf(actor_id, actor_id != '')";
			case UNIQUE -> {
				String text = textExpression(property, "property");
				yield "uniqCombinedIf(" + text + ", " + text + " != '')";
			}
			case LATEST -> "argMaxIf(" + value + ", (timestamp, received_at, cityHash64(toString(" + value + "))), isNotNull("
				+ value + "))";
			case EARLIEST -> "argMinIf(" + value + ", (timestamp, received_at, cityHash64(toString(" + value + "))), isNotNull("
				+ value + "))";
			case FIRST_SEEN -> "if(count() = 0, NULL, toUnixTimestamp64Milli(min(timestamp)))";
			case LAST_SEEN -> "if(count() = 0, NULL, toUnixTimestamp64Milli(max(timestamp)))";
			case SHARE_OF_COHORT -> "if(" + COHORT_SIZE + " = 0, NULL, 100 * uniqExactIf(actor_id, actor_id != '') / "
				+ COHORT_SIZE + ")";
			case P50 -> "quantileExactInclusive(0.5)(" + value + ")";
			case P95 -> "quantileExactInclusive(0.95)(" + value + ")";
			case P99 -> "quantileExactInclusive(0.99)(" + value + ")";
		};
	}

	/**
	 * Builds a time series query. The table is read once: one aggregation by bucket and group, which a grouped query
	 * then ranks by the plotted metric and cuts to {@code maxGroups} groups (ties by group). A group's rank is the sum
	 * of its buckets for an {@link Aggregation#additive()} metric and its highest bucket otherwise, because the other
	 * metrics (averages, uniques, percentiles) cannot be added up. The total number of groups is returned with every
	 * row so the caller can tell the series were cut.
	 *
	 * @param fromRollup read {@code events_hourly} instead of {@code events}; the caller has checked
	 *                   {@link #answerableFromRollup}
	 */
	private String seriesSql(Aggregation aggregation, RatePer ratePer, String valueProperty, List<String> groupBy, Stage inner,
		String scopeFilter, List<String> conditions, Window window, boolean fromRollup) {
		boolean grouped = !groupBy.isEmpty();
		List<String> where = new ArrayList<>();
		where.add(scopeFilter);
		where.add(fromRollup ? ROLLUP_TIME_RANGE : TIME_RANGE);
		where.addAll(conditions);

		List<String> select = new ArrayList<>();
		select.add(bucketExpression(fromRollup ? "toUnixTimestamp(hour)" : "toUnixTimestamp(timestamp)", window) + " AS "
			+ BUCKET_COLUMN);
		List<String> groupAliases = new ArrayList<>();
		for (int index = 0; index < groupBy.size(); index++) {
			groupAliases.add("group" + index);
			select.add(textExpression(groupBy.get(index), "group_by") + " AS group" + index);
		}
		List<String> innerAliases = new ArrayList<>();
		if (inner == null) {
			String reduced = fromRollup ? rollupMetric(aggregation) : metric(aggregation, valueProperty, null);
			if (aggregation == Aggregation.RATE) {
				reduced = ratePerUnit(reduced, ratePer, window.interval().seconds());
			}
			select.add(reduced + " AS " + METRIC_COLUMN);
		} else {
			for (int index = 0; index < inner.groupBy().size(); index++) {
				innerAliases.add("inner" + index);
				select.add(textExpression(inner.groupBy().get(index), "inner.group_by") + " AS inner" + index);
			}
			select.add(metric(inner.aggregation(), inner.property(), null) + " AS " + INNER_METRIC_COLUMN);
		}

		List<String> groupColumns = new ArrayList<>(groupAliases);
		groupColumns.addFirst(BUCKET_COLUMN);
		List<String> stageGroupColumns = new ArrayList<>(groupColumns);
		stageGroupColumns.addAll(innerAliases);
		String sql = "SELECT " + String.join(", ", select) + "\nFROM " + (fromRollup ? "events_hourly" : "events")
			+ "\nWHERE " + String.join(" AND ", where) + "\nGROUP BY " + String.join(", ", stageGroupColumns);
		if (inner != null) {
			sql = "SELECT " + String.join(", ", groupColumns) + ", " + metric(aggregation, null, INNER_METRIC_COLUMN) + " AS "
				+ METRIC_COLUMN + "\nFROM (\n" + sql + "\n)\nGROUP BY " + String.join(", ", groupColumns);
		}
		if (!grouped) {
			return sql + "\nORDER BY " + BUCKET_COLUMN;
		}
		String aliasList = String.join(", ", groupAliases);
		String rank = ((aggregation.additive() || aggregation == Aggregation.RATE) && inner == null ? "sum(" : "max(") + METRIC_COLUMN + ")";
		return "SELECT " + aliasList + ", point.1 AS " + BUCKET_COLUMN + ", point.2 AS " + METRIC_COLUMN + ", "
			+ TOTAL_GROUPS_COLUMN + "\nFROM (\n"
			+ "SELECT " + aliasList + ", " + rank + " AS " + RANK_COLUMN + ", groupArray((" + BUCKET_COLUMN + ", "
			+ METRIC_COLUMN + ")) AS " + POINTS_COLUMN + ", count() OVER () AS " + TOTAL_GROUPS_COLUMN + "\nFROM (\n" + sql
			+ "\n)\nGROUP BY " + aliasList + "\nORDER BY " + RANK_COLUMN + " DESC NULLS LAST, " + aliasList + "\nLIMIT "
			+ queryProperties.maxGroups() + "\n)\nARRAY JOIN " + POINTS_COLUMN + " AS point\nORDER BY " + aliasList + ", "
			+ BUCKET_COLUMN;
	}

	private static String bucketExpression(String unixTimestamp, Window window) {
		long seconds = window.interval().seconds();
		return "intDiv(" + unixTimestamp + ", " + seconds + ") * " + seconds;
	}

	private String compileFilter(QueryFilter filter, String name, Map<String, Object> parameters) {
		if (filter == null) {
			throw invalid("filters cannot contain null");
		}
		FilterOperator operator = WireNamed.parse(FilterOperator.class, filter.op(), "op");
		switch (operator) {
			case GT, LT -> {
				String expression = numericFieldExpression(filter.property());
				parameters.put(name, requireNumber(filter.value()).doubleValue());
				return expression + (operator == FilterOperator.GT ? " > " : " < ") + "{" + name + ":Float64}";
			}
			case IN -> {
				String expression = textExpression(filter.property(), "property");
				if (!(filter.value() instanceof List<?> values) || values.isEmpty()
					|| values.size() > queryProperties.maxInValues()) {
					throw invalid("in needs a list of 1 to " + queryProperties.maxInValues() + " values");
				}
				List<String> placeholders = new ArrayList<>();
				for (int position = 0; position < values.size(); position++) {
					String parameterName = name + "_" + position;
					parameters.put(parameterName, scalarText(values.get(position)));
					placeholders.add("{" + parameterName + ":String}");
				}
				return expression + " IN (" + String.join(", ", placeholders) + ")";
			}
			case CONTAINS -> {
				String expression = textExpression(filter.property(), "property");
				parameters.put(name, scalarText(filter.value()));
				return "positionUTF8(" + expression + ", {" + name + ":String}) > 0";
			}
			case STARTS_WITH, ENDS_WITH -> {
				String expression = textExpression(filter.property(), "property");
				parameters.put(name, scalarText(filter.value()));
				return (operator == FilterOperator.STARTS_WITH ? "startsWith(" : "endsWith(") + expression + ", {" + name
					+ ":String})";
			}
			default -> {
				String expression = textExpression(filter.property(), "property");
				parameters.put(name, scalarText(filter.value()));
				return expression + (operator == FilterOperator.EQ ? " = " : " != ") + "{" + name + ":String}";
			}
		}
	}

	/**
	 * Builds the expression that reads a field as text. A missing property reads as the empty string and values of
	 * mixed types compare by their text.
	 *
	 * @param field     {@code actor_id}, {@code event_name} or a property name
	 * @param fieldName the request field the value came from, for the error message
	 * @return the SQL expression
	 */
	private String textExpression(String field, String fieldName) {
		if (ACTOR_FIELD.equals(field) || EVENT_FIELD.equals(field)) {
			return field;
		}
		return "toString(properties." + quote(requireKey(field, fieldName)) + ")";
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
	 * @return the SQL expression
	 */
	private String numericExpression(String key) {
		return "accurateCastOrNull(properties." + quote(key) + ", 'Float64')";
	}

	private static String quote(String key) {
		return "`" + key + "`";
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

	private String scalarText(Object value) {
		String text;
		if (value instanceof String string) {
			text = string;
		} else if (value instanceof Boolean || value instanceof Number) {
			text = value instanceof Number number ? new BigDecimal(number.toString()).stripTrailingZeros().toPlainString()
				: value.toString();
		} else {
			throw invalid("filter values must be strings, numbers or booleans");
		}
		if (text.length() > ingestProperties.maxStringLength()) {
			throw invalid("filter values can be at most " + ingestProperties.maxStringLength() + " characters");
		}
		return text;
	}

	private static Number requireNumber(Object value) {
		if (value instanceof Number number) {
			return number;
		}
		throw invalid("gt and lt need a number");
	}

	private Window resolveWindow(QueryRequest request, boolean table) {
		Instant from = parseInstant(request.from(), "from");
		Instant to = parseInstant(request.to(), "to");
		Duration range = checkRange(from, to);
		if (table) {
			long toSeconds = to.getEpochSecond() + (to.getNano() > 0 ? 1 : 0);
			return new Window(from.getEpochSecond(), toSeconds, null);
		}
		QueryInterval requested = request.interval() == null ? QueryInterval.AUTO
			: WireNamed.parse(QueryInterval.class, request.interval(), "interval");
		QueryInterval minimum = request.minInterval() == null ? null
			: WireNamed.parse(QueryInterval.class, request.minInterval(), "min_interval");
		if (minimum == QueryInterval.AUTO) {
			throw invalid("min_interval must be a fixed interval, not auto");
		}
		QueryInterval chosen = requested;
		if (requested == QueryInterval.AUTO) {
			chosen = autoInterval(range);
			if (minimum != null && chosen.seconds() < minimum.seconds()) {
				chosen = minimum;
			}
		} else if (minimum != null && requested.seconds() < minimum.seconds()) {
			throw invalid("interval cannot be shorter than min_interval " + minimum.wireName());
		}
		return alignedWindow(from, to, chosen);
	}

	private Duration checkRange(Instant from, Instant to) {
		if (!from.isBefore(to)) {
			throw invalid("from must be before to");
		}
		Duration range = Duration.between(from, to);
		if (range.compareTo(queryProperties.maxTimeRange()) > 0) {
			throw invalid("The time range can be at most " + queryProperties.maxTimeRange().toDays() + " days");
		}
		return range;
	}

	private Window alignedWindow(Instant from, Instant to, QueryInterval interval) {
		long step = interval.seconds();
		long fromEpoch = Math.floorDiv(from.getEpochSecond(), step) * step;
		long toSeconds = to.getEpochSecond() + (to.getNano() > 0 ? 1 : 0);
		long toEpoch = Math.ceilDiv(toSeconds, step) * step;
		if ((toEpoch - fromEpoch) / step > queryProperties.maxBuckets()) {
			throw invalid("The query would return more than " + queryProperties.maxBuckets()
				+ " points. Use a longer interval or a shorter time range");
		}
		return new Window(fromEpoch, toEpoch, interval);
	}

	/**
	 * Picks the bucket width the way Grafana does: the range divided by {@code autoTargetPoints} is rounded to the
	 * nearest interval, with the halfway point between two intervals rounding up. The narrowest interval is the floor
	 * and the widest the ceiling; {@code maxBuckets} still bounds the result.
	 *
	 * @param range the length of the requested range
	 * @return the bucket width
	 */
	private QueryInterval autoInterval(Duration range) {
		double rawSeconds = (double) range.toSeconds() / queryProperties.autoTargetPoints();
		QueryInterval[] intervals = QueryInterval.values();
		QueryInterval chosen = intervals[1];
		for (int i = 2; i < intervals.length; i++) {
			double halfway = (chosen.seconds() + intervals[i].seconds()) / 2.0;
			if (rawSeconds < halfway) {
				break;
			}
			chosen = intervals[i];
		}
		return chosen;
	}

	private static Instant parseInstant(String text, String fieldName) {
		if (text == null) {
			throw invalid(fieldName + " is required");
		}
		try {
			return OffsetDateTime.parse(text).toInstant();
		} catch (DateTimeParseException exception) {
			throw invalid(fieldName + " must be an RFC 3339 date and time, like 2026-01-31T12:00:00Z");
		}
	}

	private static ApiException invalid(String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_query", message);
	}

	private record Stage(Aggregation aggregation, String property, List<String> groupBy) {
	}

	private record Metric(String key, Aggregation aggregation, String property, RatePer per) {
	}

	private record Window(long fromEpoch, long toEpoch, QueryInterval interval) {
	}
}
