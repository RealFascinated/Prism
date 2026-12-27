package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.metadata.service.SegmentService;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionValue;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.ActorCohortCount;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.ActorCohortResult;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.daily.ActorDailyCounts;
import cc.fascinated.prism.analytics.query.compiler.actor.daily.ActorDayResult;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorFamily;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorResults;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.ActorWholeRangeRetention;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.CompiledActorQuery;
import cc.fascinated.prism.analytics.query.compiler.actor.segment.SegmentCompiler;
import cc.fascinated.prism.analytics.query.compiler.shared.model.ColumnType;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindows;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.actor.ActorCoverageResponse;
import cc.fascinated.prism.analytics.query.dto.actor.QueryAcquisitionValue;
import cc.fascinated.prism.analytics.query.dto.QueryColumn;
import cc.fascinated.prism.analytics.query.dto.QueryMetric;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.QuerySeries;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Answers the {@code actors} source of the query endpoint. The request is checked against the kind's published rules,
 * bound to one pinned snapshot, and run as the compiled statements; the rows are then shaped as time series or as a table.
 * Values the data cannot yet support are null, never zero, and the snapshot's coverage travels with every answer.
 */
@Service
public class ActorQueryService {

	/** The only interval an actor query accepts: UTC days. */
	private static final String DAY_INTERVAL = "1d";

	private static final String AUTO_INTERVAL = "auto";

	private static final String HORIZON_KEY = "horizon";

	static final String ACQUISITION_STATE_KEY = "acquisition_state";

	private final ActorKindService actorKindService;
	private final ActorSnapshotService actorSnapshotService;
	private final ActorDayBackfillService actorDayBackfillService;
	private final PackRegistry packRegistry;
	private final QueryRunner queryRunner;
	private final QueryProperties queryProperties;
	private final IngestProperties ingestProperties;
	private final Clock clock;
	private final ProjectRepository projectRepository;
	private final ServerScopeResolver serverScopeResolver;
	private final SegmentService segmentService;

	/**
	 * Creates the service.
	 *
	 * @param actorKindService        reads the enabled kinds and their rules
	 * @param actorSnapshotService    pins the kind's snapshot for one query
	 * @param actorDayBackfillService reports whether the retained history is complete
	 * @param packRegistry            supplies the project type's first-activity events
	 * @param queryRunner             runs the compiled statements
	 * @param queryProperties         the query limits
	 * @param ingestProperties        the lateness allowance of the ingest, which decides when a day is settled
	 * @param clock                   the clock that dates the backfill's retention
	 * @param projectRepository       reads the project's type and retention when a dashboard is saved
	 * @param serverScopeResolver     resolves a {@code server_scope} to its server and the names routed to it
	 * @param segmentService         reads the predicate of a {@code segment} the query counts
	 */
	public ActorQueryService(ActorKindService actorKindService, ActorSnapshotService actorSnapshotService,
		ActorDayBackfillService actorDayBackfillService, PackRegistry packRegistry, QueryRunner queryRunner,
		QueryProperties queryProperties, IngestProperties ingestProperties, Clock clock,
		ProjectRepository projectRepository, ServerScopeResolver serverScopeResolver, SegmentService segmentService) {
		this.actorKindService = actorKindService;
		this.actorSnapshotService = actorSnapshotService;
		this.actorDayBackfillService = actorDayBackfillService;
		this.packRegistry = packRegistry;
		this.queryRunner = queryRunner;
		this.queryProperties = queryProperties;
		this.ingestProperties = ingestProperties;
		this.clock = clock;
		this.projectRepository = projectRepository;
		this.serverScopeResolver = serverScopeResolver;
		this.segmentService = segmentService;
	}

	/**
	 * Runs an {@code actors} query for a project the caller may view.
	 *
	 * @param projectId the authorised project, from the access check
	 * @param project   the project row, which gives its type and retention
	 * @param request   the query; {@code actor_kind} names the kind
	 * @return the series, or the table, with the coverage of the data it was read from
	 * @throws ApiException 400 {@code invalid_query} for a request the kind or the limits cannot answer, 400
	 *                      {@code unknown_actor_kind} when the project does not enable the kind, 503
	 *                      {@code query_unavailable} when ClickHouse cannot answer
	 */
	public QueryResponse query(UUID projectId, ProjectView project, QueryRequest request) {
		return queryAnswer(projectId, project, request).response();
	}

	/**
	 * Runs an {@code actors} query and reports whether its answer is complete or still building. A kind whose history
	 * backfills, or a window not yet covered, returns {@code building} or {@code partial} with no usable rows.
	 *
	 * @param projectId the authorised project, from the access check
	 * @param project   the project row, which gives its type and retention
	 * @param request   the query; {@code actor_kind} names the kind
	 * @return the answer status and the shaped response
	 * @throws ApiException 400 {@code invalid_query} for a request the kind or the limits cannot answer, 400
	 *                      {@code unknown_actor_kind} when the project does not enable the kind, 503
	 *                      {@code query_unavailable} when ClickHouse cannot answer
	 */
	ActorQueryAnswer queryAnswer(UUID projectId, ProjectView project, QueryRequest request) {
		String kindName = requireActorKind(request);
		rejectUnsupportedFields(request);
		actorKindService.require(projectId, kindName);
		ActorWindow window = window(request);
		List<RequestedMetric> requested = requestedMetrics(request);
		Instant windowStart = UtcDays.startOfDay(window.firstDay());
		Instant windowEnd = UtcDays.startOfDay(window.lastDay().plusDays(1));
		ActorSnapshotService.ActorSnapshot snapshot = actorSnapshotService.snapshot(projectId, kindName, windowStart,
			windowEnd);
		ActorPlan plan = planRequest(projectId, project, snapshot.rules(), request, window, requested);
		if (request.segment() != null) {
			plan = ActorQueryCompiler.withSegment(plan, segmentCondition(projectId, request.segment()));
		}

		ActorSnapshotService.SessionCoverage raw = snapshot.coverage();
		if (raw.builtAt() == null || raw.receiptUntil() == null || raw.historyFrom() == null) {
			return new ActorQueryAnswer("building", unavailable(window, request, plan,
				coverageResponse(raw, null, snapshot.publishedRevision(), "building", List.of(), null, null, null), requested));
		}
		LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
		boolean backfilled = !raw.fenced()
			&& actorDayBackfillService.isBackfilled(projectId, kindName, project.getRetentionDays(), today);
		ActorCoverage coverage = new ActorCoverage(raw.receiptUntil(), LocalDate.ofInstant(raw.historyFrom(), ZoneOffset.UTC),
			backfilled, ingestProperties.maxTimestampAge(), snapshot.publishedRevision(),
			snapshot.publishedRulesRevision());
		CompiledActorQuery compiled = ActorQueryCompiler.compile(plan, coverage, queryProperties);
		if (compiled.building() || compiled.scan() == null) {
			String status = compiled.building() ? "building" : "partial";
			return new ActorQueryAnswer(status, unavailable(window, request, plan,
				coverageResponse(raw, coverage, snapshot.publishedRevision(), status, List.of(), null, null, null), requested));
		}

		long startedAt = System.nanoTime();
		Map<String, QueryResult<ClickHouseRow>> rowsByStatement = HashMap.newHashMap(compiled.statements().size());
		for (ActorStatement statement : compiled.statements()) {
			rowsByStatement.put(statement.name(), queryRunner.run(statement));
		}
		long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
		QueryResponse response = switch (plan.family()) {
			case DAILY -> dailyResponse(compiled, rowsByStatement, requested, elapsedMs, window, raw);
			case COHORT -> cohortResponse(request, plan, compiled, rowsByStatement, requested, elapsedMs, window, raw);
			case SESSION -> sessionResponse(compiled, rowsByStatement, requested, elapsedMs, window, raw);
			case LIFECYCLE -> lifecycleResponse(compiled, rowsByStatement, requested, elapsedMs, window, raw);
			case OBSERVED -> observedResponse(compiled, rowsByStatement, requested, elapsedMs, window, raw);
		};
		return new ActorQueryAnswer("ok", response);
	}

	/**
	 * The status and shaped answer of one actor query.
	 *
	 * @param status   {@code ok}, {@code building} while the kind's history is backfilling, or {@code partial} when the
	 *                 window is not covered yet
	 * @param response the shaped query response
	 */
	record ActorQueryAnswer(String status, QueryResponse response) {
	}

	/**
	 * Checks a panel query at save time: its kind, metrics, window and every combination the plan refuses. It reads the
	 * kind's published rules and the project, never ClickHouse, so a dashboard is validated without running its query.
	 *
	 * @param projectId the project the dashboard belongs to, from the access check
	 * @param request   the panel query, with the time range the validator probes
	 * @throws ApiException 400 {@code invalid_query} or {@code unknown_actor_kind} for what a run would also refuse
	 */
	public void checkDefinition(UUID projectId, QueryRequest request) {
		String kindName = requireActorKind(request);
		rejectUnsupportedFields(request);
		if (request.segment() != null) {
			throw QueryErrors.invalid("segment is not available on dashboards");
		}
		ActorRules rules = actorKindService.require(projectId, kindName);
		ProjectView project = projectRepository.findById(projectId)
			.orElseThrow(() -> new IllegalStateException("project " + projectId + " does not exist"));
		planRequest(projectId, project, rules, request, window(request), requestedMetrics(request));
	}

	/**
	 * Builds the plan of a request against one kind's rules. Everything it checks is decided by the request and the rules,
	 * so the save-time check and the run share this path.
	 *
	 * @throws ApiException 400 {@code invalid_query} for a request the plan refuses
	 */
	private ActorPlan planRequest(UUID projectId, ProjectView project, ActorRules rules, QueryRequest request,
		ActorWindow window, List<RequestedMetric> requested) {
		ActorRequest actorRequest = new ActorRequest(requested.stream().map(RequestedMetric::metric).toList(),
			request.stream(), ActorPartitions.select(this.serverScopeResolver, projectId, rules, request), window,
			request.horizonDays() == null ? List.of() : request.horizonDays(),
			request.acquisitionDimension(), acquisitionValue(request.acquisitionValue()));
		ActorPlan plan = ActorQueryCompiler.plan(projectId, packRegistry.require(project.getType()), rules, actorRequest,
			project.getRetentionDays(), queryProperties);
		validateInterval(plan, request.interval());
		return plan;
	}

	/**
	 * Compiles the predicate of a segment the query counts, read from the project's saved segments.
	 *
	 * @param projectId the project the query runs in
	 * @param segment the segment's ID as the request sends it
	 * @return the predicate as a ClickHouse condition over the membership rows
	 * @throws ApiException 400 {@code invalid_query} when the value is not an ID or names no segment of the project
	 */
	private String segmentCondition(UUID projectId, String segment) {
		UUID segmentId;
		try {
			segmentId = UUID.fromString(segment);
		} catch (IllegalArgumentException exception) {
			throw QueryErrors.invalid("segment must be a segment ID");
		}
		return SegmentCompiler.condition(segmentService.findPredicate(projectId, segmentId)
			.orElseThrow(() -> QueryErrors.invalid("segment must be a segment of this project")));
	}

	/**
	 * Rejects the fields of the event and metric sources, which an actor query never takes.
	 *
	 * @throws ApiException 400 {@code invalid_query} naming the first field the actors source does not accept
	 */
	static void rejectUnsupportedFields(QueryRequest request) {
		Map<String, Boolean> unsupported = new LinkedHashMap<>();
		unsupported.put("event_name", request.eventName() != null);
		unsupported.put("metric", request.metric() != null);
		unsupported.put("property", request.property() != null);
		unsupported.put("group_by", request.groupBy() != null && !request.groupBy().isEmpty());
		unsupported.put("inner", request.inner() != null);
		unsupported.put("cohort", request.cohort() != null);
		unsupported.put("per", request.per() != null);
		unsupported.put("value_buckets", request.valueBuckets() != null);
		unsupported.put("order_by", request.orderBy() != null);
		unsupported.put("limit", request.limit() != null);
		unsupported.put("min_interval", request.minInterval() != null);
		unsupported.put("cohort_matrix", request.cohortMatrix() != null);
		unsupported.put("distribution", request.distribution() != null);
		unsupported.put("sample", request.sample() != null);
		unsupported.put("difference", request.difference() != null);
		ActorRequestFields.rejectUnsupported(unsupported, "the actors source");
	}

	/**
	 * @return the kind the request names
	 * @throws ApiException 400 {@code invalid_query} when no kind is given
	 */
	static String requireActorKind(QueryRequest request) {
		if (request.actorKind() == null) {
			throw QueryErrors.invalid("actor_kind is required with the actors source");
		}
		return request.actorKind();
	}

	/**
	 * Builds the reported window of a request.
	 *
	 * @throws ApiException 400 {@code invalid_query} when {@code to} is not after {@code from}
	 */
	static ActorWindow window(QueryRequest request) {
		return windowOf(QueryWindows.parseInstant(request.from(), "from"), QueryWindows.parseInstant(request.to(), "to"));
	}

	/**
	 * Builds the reported window between two instants. The start is the UTC day of {@code from}; the end is the UTC day of
	 * the last instant before {@code to}, so a window ending at midnight does not report the next day.
	 *
	 * @param from the inclusive start of the range
	 * @param to   the exclusive end of the range
	 * @return the UTC days the range covers
	 * @throws ApiException 400 {@code invalid_query} when {@code to} is not after {@code from}
	 */
	static ActorWindow windowOf(Instant from, Instant to) {
		if (!to.isAfter(from)) {
			throw QueryErrors.invalid("to must be after from");
		}
		return new ActorWindow(LocalDate.ofInstant(from, ZoneOffset.UTC),
			LocalDate.ofInstant(to.minusNanos(1), ZoneOffset.UTC));
	}

	/**
	 * Resolves the requested metrics, from {@code aggregation} or from {@code metrics}, with the key each is reported under.
	 *
	 * @throws ApiException 400 {@code invalid_query} for an unknown or unavailable metric, or a metric with a property
	 */
	private static List<RequestedMetric> requestedMetrics(QueryRequest request) {
		boolean hasMetrics = request.metrics() != null && !request.metrics().isEmpty();
		List<RequestedMetric> requested = new ArrayList<>();
		if (hasMetrics) {
			if (request.aggregation() != null) {
				throw QueryErrors.invalid("aggregation and metrics cannot be used together");
			}
			for (QueryMetric metric : request.metrics()) {
				if (metric == null) {
					throw QueryErrors.invalid("metrics cannot contain null");
				}
				if (metric.property() != null || metric.per() != null) {
					throw QueryErrors.invalid("actor metrics take no property or per");
				}
				requested.add(new RequestedMetric(metric.key(), actorMetric(metric.aggregation())));
			}
		} else if (request.aggregation() != null) {
			ActorMetric metric = actorMetric(request.aggregation());
			requested.add(new RequestedMetric(metric.wireName(), metric));
		} else {
			throw QueryErrors.invalid("name one actor metric in aggregation or metrics");
		}
		long distinctKeys = requested.stream().map(RequestedMetric::key).distinct().count();
		if (distinctKeys != requested.size()) {
			throw QueryErrors.invalid("metric keys must be unique");
		}
		return List.copyOf(requested);
	}

	/**
	 * @return the actor metric with the wire name, which is rejected when it is unknown
	 */
	private static ActorMetric actorMetric(String wireName) {
		for (ActorMetric candidate : ActorMetric.values()) {
			if (candidate.wireName().equals(wireName)) {
				return candidate;
			}
		}
		throw QueryErrors.invalid("unknown actor metric " + wireName);
	}

	/**
	 * @return the acquisition group the request selects, or {@code null} when it selects none
	 */
	private static ActorAcquisitionValue acquisitionValue(QueryAcquisitionValue value) {
		return value == null ? null : new ActorAcquisitionValue(value.present(), value.value());
	}

	/**
	 * Checks the interval against the query's shape: daily and lifecycle metrics need a day interval, session and observed
	 * queries are a single row, and a cohort query is a time series only when it has an interval.
	 *
	 * @throws ApiException 400 {@code invalid_query} when the interval does not fit the metrics
	 */
	private static void validateInterval(ActorPlan plan, String interval) {
		if (interval != null && !DAY_INTERVAL.equals(interval) && !AUTO_INTERVAL.equals(interval)) {
			throw QueryErrors.invalid("interval must be 1d or auto for the actors source");
		}
		switch (plan.family()) {
			case DAILY, LIFECYCLE -> {
				if (interval == null) {
					throw QueryErrors.invalid("these actor metrics need interval 1d or auto");
				}
			}
			case SESSION, OBSERVED -> {
				if (interval != null) {
					throw QueryErrors.invalid("these actor metrics are one row; leave out interval");
				}
			}
			case COHORT -> {
				if (interval == null && plan.metrics().contains(ActorMetric.CHURN)) {
					throw QueryErrors.invalid("churn is only reported as a time series; give interval 1d or auto");
				}
			}
		}
	}

	/**
	 * Keeps the planned shape when the kind or window has no data to read.
	 *
	 * @param window the requested days
	 * @param request the query, which selects the table or time series shape
	 * @param plan the validated actor query
	 * @param coverage why the values are unavailable
	 * @param requested the requested metric keys
	 * @return the empty answer
	 */
	private static QueryResponse unavailable(ActorWindow window, QueryRequest request, ActorPlan plan,
		ActorCoverageResponse coverage, List<RequestedMetric> requested) {
		if (request.interval() != null) {
			List<QuerySeries> series = new ArrayList<>();
			if (plan.family() == ActorFamily.COHORT) {
				for (int horizon : plan.horizonDays()) {
					series.addAll(nullSeries(requested, window, cohortGroup(plan.acquisitionDimension(), horizon, ActorSql.ALL_GROUP, "")));
				}
			} else {
				series.addAll(nullSeries(requested, window, Map.of()));
			}
			return seriesResponse(window, 0, series, coverage);
		}
		Instant from = UtcDays.startOfDay(window.firstDay());
		Instant to = UtcDays.startOfDay(window.lastDay().plusDays(1));
		if (plan.family() == ActorFamily.COHORT) {
			return new QueryResponse(from, to, 0, null, null, null,
				cohortTableColumns(plan.acquisitionDimension(), requested, false), List.of(), 0L, false, null, null, coverage, null, null, null, null, null, null, null);
		}
		List<QueryColumn> columns = new ArrayList<>();
		List<Object> nulls = new ArrayList<>();
		for (RequestedMetric metric : requested) {
			columns.add(new QueryColumn(metric.key(), ColumnType.METRIC.wireName()));
			nulls.add(null);
		}
		return new QueryResponse(from, to, 0, null, null, null, columns, List.of(nulls), 1L, false, null, null,
			coverage, null, null, null, null, null, null, null);
	}

	/**
	 * Shapes a daily answer as one series per metric over the window's days. Days the counts cannot yet support are null.
	 */
	private QueryResponse dailyResponse(CompiledActorQuery compiled,
		Map<String, QueryResult<ClickHouseRow>> rowsByStatement, List<RequestedMetric> requested, long elapsedMs,
		ActorWindow window, ActorSnapshotService.SessionCoverage raw) {
		ActorDailyCounts counts = new ActorDailyCounts(
			dayCounts(rowsByStatement.get("actor_days"), "dau"),
			dayCounts(rowsByStatement.get("actor_days"), "wau"),
			dayCounts(rowsByStatement.get("actor_days"), "mau"),
			dayCounts(rowsByStatement.get("actor_days"), "new_actors"),
			dayCounts(rowsByStatement.get("actor_days"), "returning_actors"),
			dayCounts(rowsByStatement.get("entries_total"), "entries"),
			dayCounts(rowsByStatement.get("entry_first_days"), "new_entries"));
		ActorCoverage coverage = compiled.coverage();
		List<ActorDayResult> results = ActorResults.daily(compiled.scan(), coverage, counts);
		Map<LocalDate, ActorDayResult> byDay = new HashMap<>();
		results.forEach((result) -> byDay.put(result.day(), result));
		List<QuerySeries> series = new ArrayList<>();
		for (RequestedMetric metric : requested) {
			List<Double> values = new ArrayList<>();
			for (LocalDate day : days(window)) {
				ActorDayResult result = byDay.get(day);
				values.add(result == null ? null : dailyValue(result, metric.metric()));
			}
			series.add(new QuerySeries(metric.key(), Map.of(), values));
		}
		return seriesResponse(window, elapsedMs, series, coverageResponse(raw, coverage, compiled.scan(), window, null, null, null));
	}

	/**
	 * Shapes a cohort answer. With an interval it is one series per metric, horizon and acquisition group over the cohort
	 * days; without one it is a whole-range table with one row per horizon and group.
	 */
	private QueryResponse cohortResponse(QueryRequest request, ActorPlan plan, CompiledActorQuery compiled,
		Map<String, QueryResult<ClickHouseRow>> rowsByStatement, List<RequestedMetric> requested, long elapsedMs,
		ActorWindow window, ActorSnapshotService.SessionCoverage raw) {
		List<ActorCohortCount> cells = cohortCells(rowsByStatement.get("cohorts"));
		ActorCoverage coverage = compiled.coverage();
		Map<String, List<ActorCohortCount>> cellsByGroup = new LinkedHashMap<>();
		for (ActorCohortCount cell : cells) {
			cellsByGroup.computeIfAbsent(groupKey(cell.groupState(), cell.groupValue()), (key) -> new ArrayList<>()).add(cell);
		}
		String dimension = plan.acquisitionDimension();
		if (request.interval() != null) {
			List<ActorCohortResult> results = ActorResults.cohorts(compiled.scan(), coverage, cells);
			Map<String, List<ActorCohortResult>> resultsByKey = new LinkedHashMap<>();
			for (ActorCohortResult result : results) {
				resultsByKey.computeIfAbsent(seriesKey(result.horizon(), result.groupState(), result.groupValue()),
					(key) -> new ArrayList<>()).add(result);
			}
			List<QuerySeries> series = new ArrayList<>();
			for (Map.Entry<String, List<ActorCohortResult>> entry : resultsByKey.entrySet()) {
				ActorCohortResult first = entry.getValue().getFirst();
				Map<String, String> group = cohortGroup(dimension, first.horizon(), first.groupState(), first.groupValue());
				Map<LocalDate, ActorCohortResult> byDay = new HashMap<>();
				entry.getValue().forEach((result) -> byDay.put(result.day(), result));
				for (RequestedMetric metric : requested) {
					if (metric.metric() == ActorMetric.CHURN && !ActorSql.ALL_GROUP.equals(first.groupState())) {
						continue;
					}
					List<Double> values = new ArrayList<>();
					for (LocalDate day : days(window)) {
						ActorCohortResult result = byDay.get(day);
						values.add(result == null ? null : cohortValue(result, metric.metric()));
					}
					series.add(new QuerySeries(metric.key(), group, values));
				}
			}
			return seriesResponse(window, elapsedMs, series, coverageResponse(raw, coverage, compiled.scan(), window, null, null, null));
		}
		List<QueryColumn> columns = cohortTableColumns(dimension, requested, true);
		List<List<Object>> rows = new ArrayList<>();
		for (Map.Entry<String, List<ActorCohortCount>> entry : cellsByGroup.entrySet()) {
			ActorCohortCount sample = entry.getValue().getFirst();
			for (int horizon : plan.horizonDays()) {
				ActorWholeRangeRetention whole = ActorResults.wholeRange(compiled.scan(), coverage, entry.getValue(), horizon);
				List<Object> row = new ArrayList<>();
				if (dimension != null) {
					row.add(groupLabel(sample.groupState(), sample.groupValue()));
					row.add(sample.groupState());
				}
				row.add(String.valueOf(horizon));
				for (RequestedMetric metric : requested) {
					row.add(switch (metric.metric()) {
						case COHORT_SIZE -> whole.cohortSize() == null ? null : (double) whole.cohortSize();
						case RETAINED_ACTORS -> whole.retainedActors() == null ? null : (double) whole.retainedActors();
						case RETENTION -> whole.retention();
						default -> throw QueryErrors.invalid(metric.key() + " is not reported as a whole-range table");
					});
				}
				row.add((double) whole.immatureCohorts());
				row.add((double) whole.truncatedCohorts());
				rows.add(row);
			}
		}
		return new QueryResponse(UtcDays.startOfDay(window.firstDay()),
			UtcDays.startOfDay(window.lastDay().plusDays(1)), elapsedMs, null, null, null,
			columns, rows, (long) rows.size(), false, null, null,
			coverageResponse(raw, coverage, compiled.scan(), window, null, null, null), null, null, null, null, null, null, null);
	}

	/**
	 * Shapes the session totals as one row with the requested columns.
	 */
	private QueryResponse sessionResponse(CompiledActorQuery compiled,
		Map<String, QueryResult<ClickHouseRow>> rowsByStatement, List<RequestedMetric> requested, long elapsedMs,
		ActorWindow window, ActorSnapshotService.SessionCoverage raw) {
		QueryResult<ClickHouseRow> rows = rowsByStatement.get("session_totals");
		ClickHouseRow row = rows == null || rows.isEmpty() ? null : rows.getFirst();
		List<QueryColumn> columns = new ArrayList<>();
		List<Object> cells = new ArrayList<>();
		for (RequestedMetric metric : requested) {
			columns.add(new QueryColumn(metric.key(), ColumnType.METRIC.wireName()));
			cells.add(row == null || !row.hasValue(sessionColumn(metric.metric())) ? null
				: row.getDouble(sessionColumn(metric.metric())));
		}
		ActorCoverage coverage = compiled.coverage();
		Long estimated = row == null || !row.hasValue("estimated_closed_sessions") ? null
			: row.getLong("estimated_closed_sessions");
		Long incomplete = row == null || !row.hasValue("incomplete_sessions") ? null : row.getLong("incomplete_sessions");
		Long censored = row == null || !row.hasValue("censored_sessions") ? null : row.getLong("censored_sessions");
		return new QueryResponse(UtcDays.startOfDay(window.firstDay()),
			UtcDays.startOfDay(window.lastDay().plusDays(1)), elapsedMs, null, null, null,
			columns, List.of(cells), 1L, false, null, null,
			coverageResponse(raw, coverage, compiled.scan(), window, estimated, incomplete, censored), null, null, null, null, null, null, null);
	}

	/**
	 * Shapes the observed row as one row with a column per requested metric. A window with no active actor gives null for
	 * both timestamps.
	 */
	private QueryResponse observedResponse(CompiledActorQuery compiled,
		Map<String, QueryResult<ClickHouseRow>> rowsByStatement, List<RequestedMetric> requested, long elapsedMs,
		ActorWindow window, ActorSnapshotService.SessionCoverage raw) {
		QueryResult<ClickHouseRow> rows = rowsByStatement.get("observed");
		ClickHouseRow row = rows == null || rows.isEmpty() ? null : rows.getFirst();
		List<QueryColumn> columns = new ArrayList<>();
		List<Object> cells = new ArrayList<>();
		for (RequestedMetric metric : requested) {
			columns.add(new QueryColumn(metric.key(), ColumnType.METRIC.wireName()));
			String column = observedColumn(metric.metric());
			cells.add(row == null || !row.hasValue(column) ? null : (double) row.getLong(column));
		}
		return new QueryResponse(UtcDays.startOfDay(window.firstDay()),
			UtcDays.startOfDay(window.lastDay().plusDays(1)), elapsedMs, null, null, null,
			columns, List.of(cells), 1L, false, null, null,
			coverageResponse(raw, compiled.coverage(), compiled.scan(), window, null, null, null), null, null, null, null, null, null, null);
	}

	/**
	 * @return the column of the observed row the metric reads
	 */
	private static String observedColumn(ActorMetric metric) {
		return switch (metric) {
			case FIRST_SEEN -> "first_seen_ms";
			case LAST_SEEN -> "last_seen_ms";
			default -> throw QueryErrors.invalid(metric.wireName() + " is not an observed metric");
		};
	}

	/**
	 * Shapes the lifecycle rows as one series per metric over the window's days. Days after the watermark stay null, since
	 * the statement reads them as empty.
	 */
	private QueryResponse lifecycleResponse(CompiledActorQuery compiled,
		Map<String, QueryResult<ClickHouseRow>> rowsByStatement, List<RequestedMetric> requested, long elapsedMs,
		ActorWindow window, ActorSnapshotService.SessionCoverage raw) {
		QueryResult<ClickHouseRow> rows = rowsByStatement.get("lifecycle");
		ActorCoverage coverage = compiled.coverage();
		List<QuerySeries> series = new ArrayList<>(requested.size());
		for (RequestedMetric metric : requested) {
			Double[] values = new Double[(int) window.dayCount()];
			if (rows != null && !rows.isEmpty()) {
				lifecycleValues(compiled, window, rows, rows.findColumn(lifecycleColumn(metric.metric())), values);
			}
			series.add(new QuerySeries(metric.key(), Map.of(), Arrays.asList(values)));
		}
		return seriesResponse(window, elapsedMs, series, coverageResponse(raw, coverage, compiled.scan(), window, null, null, null));
	}

	/**
	 * Fills one lifecycle metric by day index, skipping days outside the window or the scanned range.
	 *
	 * @param compiled    the compiled query, whose scan bounds the days that hold values
	 * @param window      the requested days
	 * @param rows        the lifecycle rows, one per day index
	 * @param valueColumn the position of the metric's column, or -1 when the result lacks it
	 * @param values      the values by day index, filled in place
	 */
	private static void lifecycleValues(CompiledActorQuery compiled, ActorWindow window, QueryResult<ClickHouseRow> rows,
		int valueColumn, Double[] values) {
		int dayIndexColumn = rows.column("day_index");
		for (ClickHouseRow row : rows) {
			int index = (int) row.getLong(dayIndexColumn);
			if (index < 0 || index >= values.length) {
				continue;
			}
			LocalDate day = window.firstDay().plusDays(index);
			if (day.isBefore(compiled.scan().scanFrom()) || day.isAfter(compiled.scan().lastDay())) {
				continue;
			}
			values[index] = row.hasValue(valueColumn) ? row.getDouble(valueColumn) : null;
		}
	}

	/**
	 * @return the value of one daily metric, or null when the metric is not in the result
	 */
	private static Double dailyValue(ActorDayResult result, ActorMetric metric) {
		if (metric == ActorMetric.STICKINESS) {
			return result.stickiness();
		}
		Long value = switch (metric) {
			case DAU -> result.dau();
			case WAU -> result.wau();
			case MAU -> result.mau();
			case NEW_ACTORS -> result.newActors();
			case RETURNING_ACTORS -> result.returningActors();
			case NEW_ENTRIES -> result.newEntries();
			case RETURNING_ENTRIES -> result.returningEntries();
			default -> null;
		};
		return value == null ? null : value.doubleValue();
	}

	/**
	 * @return the value of one cohort metric, or null when the metric is not reported as a series
	 */
	private static Double cohortValue(ActorCohortResult result, ActorMetric metric) {
		return switch (metric) {
			case COHORT_SIZE -> result.cohortSize() == null ? null : (double) result.cohortSize();
			case RETAINED_ACTORS -> result.retainedActors() == null ? null : (double) result.retainedActors();
			case RETENTION -> result.retention();
			case CHURN -> result.churn();
			default -> null;
		};
	}

	/**
	 * @return the column a session total reports the metric in
	 */
	private static String sessionColumn(ActorMetric metric) {
		return switch (metric) {
			case SESSIONS -> "sessions";
			case SESSION_STARTERS -> "starters";
			case SESSIONS_PER_ACTOR -> "sessions_per_actor";
			case AVG_SESSION_MS -> "avg_session_ms";
			case MEDIAN_SESSION_MS -> "median_session_ms";
			default -> throw QueryErrors.invalid(metric.wireName() + " is not a session total");
		};
	}

	/**
	 * @return the column of the lifecycle row the metric reads
	 */
	private static String lifecycleColumn(ActorMetric metric) {
		return switch (metric) {
			case CONNECTED_MS -> "connected_ms";
			case ACTIVE_MS -> "active_ms";
			case CCU -> "ccu";
			case PCU -> "pcu";
			default -> throw QueryErrors.invalid(metric.wireName() + " is not a lifecycle metric");
		};
	}

	/**
	 * Reads one count column of a daily statement by day. A statement or column that was not requested gives null, not an empty map.
	 */
	private static Map<LocalDate, Long> dayCounts(QueryResult<ClickHouseRow> rows, String column) {
		if (rows == null) {
			return null;
		}
		Map<LocalDate, Long> counts = HashMap.newHashMap(rows.size());
		if (rows.isEmpty()) {
			return counts;
		}
		int countColumn = rows.findColumn(column);
		if (countColumn < 0) {
			return null;
		}
		int dayColumn = rows.column("day");
		for (ClickHouseRow row : rows) {
			counts.put(LocalDate.parse(row.getString(dayColumn)), row.getLong(countColumn));
		}
		return counts;
	}

	/**
	 * Reads the cohort grid cells of the cohort statement.
	 */
	private static List<ActorCohortCount> cohortCells(QueryResult<ClickHouseRow> rows) {
		if (rows == null || rows.isEmpty()) {
			return List.of();
		}
		int cohortDayColumn = rows.column("cohort_day");
		int horizonColumn = rows.column("horizon");
		int groupStateColumn = rows.column("group_state");
		int groupValueColumn = rows.column("group_value");
		int entrantsColumn = rows.column("entrants");
		int returnedColumn = rows.column("returned_actors");
		int baselineColumn = rows.column("baseline");
		int churnedColumn = rows.column("churned");
		List<ActorCohortCount> cells = new ArrayList<>(rows.size());
		for (ClickHouseRow row : rows) {
			cells.add(new ActorCohortCount(LocalDate.parse(row.getString(cohortDayColumn)), (int) row.getLong(horizonColumn),
				row.getString(groupStateColumn), row.getString(groupValueColumn), row.getLong(entrantsColumn),
				row.getLong(returnedColumn), row.getLong(baselineColumn), row.getLong(churnedColumn)));
		}
		return cells;
	}

	private static String groupKey(String groupState, String groupValue) {
		return groupState + "\u0000" + groupValue;
	}

	private static String seriesKey(int horizon, String groupState, String groupValue) {
		return horizon + "\u0000" + groupKey(groupState, groupValue);
	}

	/**
	 * @return the label a group shows: the first-touch value of a value group, otherwise its state
	 */
	private static String groupLabel(String groupState, String groupValue) {
		return "value".equals(groupState) ? groupValue : groupState;
	}

	/**
	 * @return the group labels of one cohort series: its horizon and, when grouped, its acquisition dimension
	 */
	private static Map<String, String> cohortGroup(String dimension, int horizon, String state, String value) {
		Map<String, String> group = new LinkedHashMap<>();
		group.put(HORIZON_KEY, String.valueOf(horizon));
		if (dimension != null) {
			group.put(ACQUISITION_STATE_KEY, state);
			group.put(acquisitionColumn(dimension), groupLabel(state, value));
		}
		return group;
	}

	static String acquisitionColumn(String dimension) {
		if (HORIZON_KEY.equals(dimension) || ACQUISITION_STATE_KEY.equals(dimension)) {
			return "acquisition:" + dimension;
		}
		return dimension;
	}

	/**
	 * Includes group state and maturity counts when the query can read a cohort grid.
	 *
	 * @param dimension the selected acquisition dimension, or {@code null}
	 * @param requested the requested metrics
	 * @param hasGrid whether a cohort grid was read
	 * @return the table column definitions
	 */
	private static List<QueryColumn> cohortTableColumns(String dimension, List<RequestedMetric> requested, boolean hasGrid) {
		List<QueryColumn> columns = new ArrayList<>();
		if (dimension != null) {
			columns.add(new QueryColumn(acquisitionColumn(dimension), ColumnType.GROUP.wireName()));
			if (hasGrid) {
				columns.add(new QueryColumn(ACQUISITION_STATE_KEY, ColumnType.GROUP.wireName()));
			}
		}
		columns.add(new QueryColumn(HORIZON_KEY, ColumnType.GROUP.wireName()));
		for (RequestedMetric metric : requested) {
			columns.add(new QueryColumn(metric.key(), ColumnType.METRIC.wireName()));
		}
		if (hasGrid) {
			columns.add(new QueryColumn("immature_cohorts", ColumnType.METRIC.wireName()));
			columns.add(new QueryColumn("truncated_cohorts", ColumnType.METRIC.wireName()));
		}
		return columns;
	}

	static ActorCoverageResponse coverageResponse(ActorSnapshotService.SessionCoverage raw, ActorCoverage coverage,
		long revision, String status, List<ActorCoverageResponse.ActorCoverageGap> gaps, Long estimated, Long incomplete,
		Long censored) {
		return new ActorCoverageResponse(raw.historyFrom(), raw.receiptUntil(), raw.builtAt(),
			coverage == null ? null : coverage.settledThrough(), coverage == null ? null : coverage.provisionalFrom(),
			revision, status, gaps, estimated, incomplete, censored);
	}

	/**
	 * Builds coverage for a window with a scan. Unavailable days make the coverage partial and expired days are listed
	 * as gaps.
	 */
	static ActorCoverageResponse coverageResponse(ActorSnapshotService.SessionCoverage raw, ActorCoverage coverage,
		ActorScan scan, ActorWindow window, Long estimated, Long incomplete, Long censored) {
		List<ActorCoverageResponse.ActorCoverageGap> gaps = new ArrayList<>();
		if (window.firstDay().isBefore(scan.scanFrom())) {
			LocalDate gapEnd = scan.scanFrom().isBefore(window.lastDay().plusDays(1))
				? scan.scanFrom()
				: window.lastDay().plusDays(1);
			gaps.add(new ActorCoverageResponse.ActorCoverageGap(window.firstDay(), gapEnd));
		}
		String status = gaps.isEmpty() && !scan.lastDay().isBefore(window.lastDay()) ? "ready" : "partial";
		return coverageResponse(raw, coverage, coverage.publishedRevision(), status, gaps, estimated, incomplete, censored);
	}

	/**
	 * @return the days of the window, ascending
	 */
	private static List<LocalDate> days(ActorWindow window) {
		return window.firstDay().datesUntil(window.lastDay().plusDays(1)).toList();
	}

	/**
	 * @return the start of every window day, in epoch seconds
	 */
	private static List<Long> dayTimestamps(ActorWindow window) {
		return days(window).stream().map((day) -> UtcDays.startOfDay(day).getEpochSecond()).toList();
	}

	private static List<QuerySeries> nullSeries(List<RequestedMetric> requested, ActorWindow window, Map<String, String> group) {
		List<QuerySeries> series = new ArrayList<>();
		List<Double> values = java.util.Collections.nCopies(Math.toIntExact(window.dayCount()), null);
		for (RequestedMetric metric : requested) {
			series.add(new QuerySeries(metric.key(), group, values));
		}
		return series;
	}

	/**
	 * Wraps series in the time-series response shape.
	 */
	private static QueryResponse seriesResponse(ActorWindow window, long elapsedMs, List<QuerySeries> series,
		ActorCoverageResponse coverage) {
		return new QueryResponse(UtcDays.startOfDay(window.firstDay()),
			UtcDays.startOfDay(window.lastDay().plusDays(1)), elapsedMs, DAY_INTERVAL,
			dayTimestamps(window), series, null, null, null, null, null, null, coverage, null, null, null, null, null, null, null);
	}

	/**
	 * A metric the request asked for, with the key it is reported under.
	 *
	 * @param key    the key of the series or column
	 * @param metric the metric
	 */
	private record RequestedMetric(String key, ActorMetric metric) {
	}
}
