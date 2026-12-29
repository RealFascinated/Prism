package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.metadata.service.SegmentService;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorFamily;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorResults;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionValue;
import cc.fascinated.prism.analytics.query.compiler.actor.daily.ActorDailyCounts;
import cc.fascinated.prism.analytics.query.compiler.actor.daily.ActorDailySql;
import cc.fascinated.prism.analytics.query.compiler.actor.daily.ActorDayResult;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.PresenceWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.ActorCohortCount;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.ActorCohortResult;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.ActorWholeRangeRetention;
import cc.fascinated.prism.analytics.query.compiler.actor.segment.SegmentCompiler;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.model.ColumnType;
import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindows;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryColumn;
import cc.fascinated.prism.analytics.query.dto.QueryMetric;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse.QueryResponseBuilder;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.QuerySeries;
import cc.fascinated.prism.analytics.query.dto.actor.QueryAcquisitionValue;
import cc.fascinated.prism.analytics.query.service.actor.ActorAnswerCoverageResolver.ActorAnswerCoverage;
import cc.fascinated.prism.analytics.query.service.actor.ActorRequestFields.Field;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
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
	private final ActorAnswerCoverageResolver coverageResolver;
	private final PackRegistry packRegistry;
	private final QueryRunner queryRunner;
	private final PresenceReader presenceReader;
	private final ActorCountReader countReader;
	private final QueryProperties queryProperties;
	private final ProjectRepository projectRepository;
	private final ServerScopeResolver serverScopeResolver;
	private final SegmentService segmentService;

	/**
	 * Creates the service.
	 *
	 * @param actorKindService        reads the enabled kinds and their rules
	 * @param coverageResolver        pins the actor snapshot and reports the answer's coverage
	 * @param packRegistry            supplies the project type's first-activity events
	 * @param queryRunner             runs the compiled statements
	 * @param presenceReader          reads how many actors were connected when
	 * @param queryProperties         the query limits
	 * @param projectRepository       reads the project's type and retention when a dashboard is saved
	 * @param serverScopeResolver     resolves a {@code server_scope} to its server and the names routed to it
	 * @param segmentService         reads the predicate of a {@code segment} the query counts
	 */
	public ActorQueryService(ActorKindService actorKindService, ActorAnswerCoverageResolver coverageResolver,
		PackRegistry packRegistry, QueryRunner queryRunner, PresenceReader presenceReader, ActorCountReader countReader,
		QueryProperties queryProperties, ProjectRepository projectRepository, ServerScopeResolver serverScopeResolver,
		SegmentService segmentService) {
		this.actorKindService = actorKindService;
		this.coverageResolver = coverageResolver;
		this.packRegistry = packRegistry;
		this.queryRunner = queryRunner;
		this.presenceReader = presenceReader;
		this.countReader = countReader;
		this.queryProperties = queryProperties;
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
	 * is still being built, or a window not yet covered, returns {@code building} or {@code partial} with no usable rows.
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
		ActorAnswerCoverage answer = this.coverageResolver.resolve(projectId, kindName,
			window, (rules) -> {
				ActorPlan planned = planRequest(projectId, project, rules, request, window, requested);
				return request.segment() == null ? planned
					: ActorQueryCompiler.withSegment(planned, segmentCondition(projectId, request.segment()));
			});
		if (!answer.ready()) {
			return new ActorQueryAnswer(answer.status(), unavailable(answer, request, requested));
		}

		long startedAt = System.nanoTime();
		List<ActorStatement> statements = answer.compiled().statements();
		Map<String, QueryResult<ClickHouseRow>> rowsByStatement = HashMap.newHashMap(statements.size());
		if (!statements.isEmpty()) {
			List<QueryResult<ClickHouseRow>> results = queryRunner.runAll(statements);
			for (int index = 0; index < results.size(); index++) {
				rowsByStatement.put(statements.get(index).name(), results.get(index));
			}
		}
		return new ActorQueryAnswer("ok", switch (answer.plan().family()) {
			case DAILY -> dailyResponse(answer, rowsByStatement, requested, startedAt);
			case COHORT -> cohortResponse(answer, request, rowsByStatement, requested, startedAt);
			case SESSION -> sessionResponse(answer, requested, startedAt);
			case LIFECYCLE -> lifecycleResponse(answer, requested, startedAt);
			case OBSERVED -> observedResponse(answer, rowsByStatement, requested, startedAt);
		});
	}

	/**
	 * The status and shaped answer of one actor query.
	 *
	 * @param status   {@code ok}, {@code building} while the kind's history is being built, or {@code partial} when the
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
		ActorRequestFields.rejectAllExcept(request, "the actors source", EnumSet.of(
			Field.AGGREGATION, Field.METRICS, Field.INTERVAL, Field.STREAM, Field.FILTERS, Field.HORIZON_DAYS,
			Field.ACQUISITION_DIMENSION, Field.ACQUISITION_VALUE, Field.PRESENCE));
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
				requested.add(new RequestedMetric(metric.key(),
					WireNamed.parse(ActorMetric.class, metric.aggregation(), "aggregation")));
			}
		} else if (request.aggregation() != null) {
			ActorMetric metric = WireNamed.parse(ActorMetric.class, request.aggregation(), "aggregation");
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
	 * @param answer the validated plan, and why its values are unavailable
	 * @param request the query, which selects the table or time series shape
	 * @param requested the requested metric keys
	 * @return the empty answer
	 */
	private static QueryResponse unavailable(ActorAnswerCoverage answer, QueryRequest request,
		List<RequestedMetric> requested) {
		ActorPlan plan = answer.plan();
		long startedAt = System.nanoTime();
		if (request.interval() == null) {
			return plan.family() == ActorFamily.COHORT
				? table(answer.respond(startedAt), cohortTableColumns(plan.acquisitionDimension(), requested, false), List.of())
				: onlyRow(answer.respond(startedAt), requested, (metric) -> null);
		}
		List<Map<String, String>> groups = plan.family() == ActorFamily.COHORT
			? plan.horizonDays().stream()
				.map((horizon) -> cohortGroup(plan.acquisitionDimension(), horizon, ActorSql.ALL_GROUP, "")).toList()
			: List.of(Map.of());
		List<Double> values = Collections.nCopies(Math.toIntExact(plan.window().dayCount()), null);
		List<QuerySeries> series = new ArrayList<>();
		for (Map<String, String> group : groups) {
			for (RequestedMetric metric : requested) {
				series.add(new QuerySeries(metric.key(), group, values));
			}
		}
		return seriesResponse(answer, startedAt, series);
	}

	/**
	 * Shapes a daily answer as one series per metric over the window's days. Days the counts cannot yet support are null.
	 */
	private QueryResponse dailyResponse(ActorAnswerCoverage answer, Map<String, QueryResult<ClickHouseRow>> rowsByStatement,
		List<RequestedMetric> requested, long startedAt) {
		ActorPlan plan = answer.plan();
		ActorScan scan = answer.scan();
		ActorDailyCounts counts = plan.isCounted(scan) ? countReader.daily(plan, scan)
			: ActorDailyShaper.counts(scan, ActorDailySql.longestWindow(plan), rowsByStatement.get("active_days"),
				rowsByStatement.get("entries"));
		List<ActorDayResult> results = ActorResults.daily(scan, answer.compiled().coverage(), counts);
		Map<LocalDate, ActorDayResult> byDay = new HashMap<>();
		results.forEach((result) -> byDay.put(result.day(), result));
		List<QuerySeries> series = new ArrayList<>();
		for (RequestedMetric metric : requested) {
			List<Double> values = new ArrayList<>();
			for (LocalDate day : days(plan.window())) {
				ActorDayResult result = byDay.get(day);
				values.add(result == null ? null : dailyValue(result, metric.metric()));
			}
			series.add(new QuerySeries(metric.key(), Map.of(), values));
		}
		return seriesResponse(answer, startedAt, series);
	}

	/**
	 * Shapes a cohort answer. With an interval it is one series per metric, horizon and acquisition group over the cohort
	 * days; without one it is a whole-range table with one row per horizon and group.
	 */
	private QueryResponse cohortResponse(ActorAnswerCoverage answer, QueryRequest request,
		Map<String, QueryResult<ClickHouseRow>> rowsByStatement, List<RequestedMetric> requested, long startedAt) {
		ActorPlan plan = answer.plan();
		ActorScan scan = answer.scan();
		ActorCoverage coverage = answer.compiled().coverage();
		List<ActorCohortCount> cells = plan.isCounted(scan) ? countReader.cohorts(plan, scan)
			: ActorCohortShaper.cells(plan, scan, rowsByStatement.get("cohorts"));
		Map<String, List<ActorCohortCount>> cellsByGroup = new LinkedHashMap<>();
		for (ActorCohortCount cell : cells) {
			cellsByGroup.computeIfAbsent(groupKey(cell.groupState(), cell.groupValue()), (key) -> new ArrayList<>()).add(cell);
		}
		String dimension = plan.acquisitionDimension();
		if (request.interval() != null) {
			List<ActorCohortResult> results = ActorResults.cohorts(scan, coverage, cells);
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
					for (LocalDate day : days(plan.window())) {
						ActorCohortResult result = byDay.get(day);
						values.add(result == null ? null : cohortValue(result, metric.metric()));
					}
					series.add(new QuerySeries(metric.key(), group, values));
				}
			}
			return seriesResponse(answer, startedAt, series);
		}
		List<QueryColumn> columns = cohortTableColumns(dimension, requested, true);
		List<List<Object>> rows = new ArrayList<>();
		for (Map.Entry<String, List<ActorCohortCount>> entry : cellsByGroup.entrySet()) {
			ActorCohortCount sample = entry.getValue().getFirst();
			for (int horizon : plan.horizonDays()) {
				ActorWholeRangeRetention whole = ActorResults.wholeRange(scan, coverage, entry.getValue(), horizon);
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
		return table(answer.respond(startedAt), columns, rows);
	}

	/**
	 * Shapes the session totals as one row with the requested columns.
	 */
	private QueryResponse sessionResponse(ActorAnswerCoverage answer, List<RequestedMetric> requested, long startedAt) {
		ActorCountReader.SessionTotals totals = countReader.sessions(answer.plan(), answer.scan());
		return onlyRow(answer.respond(startedAt).coverage(answer.response().withSessions(totals.estimated(), totals.open(),
			totals.censored())), requested, (metric) -> sessionValue(totals, metric));
	}

	/**
	 * Shapes the observed row as one row with a column per requested metric. A window with no active actor gives null for
	 * both timestamps.
	 */
	private QueryResponse observedResponse(ActorAnswerCoverage answer,
		Map<String, QueryResult<ClickHouseRow>> rowsByStatement, List<RequestedMetric> requested, long startedAt) {
		ActorPlan plan = answer.plan();
		ClickHouseRow bounds = rowsByStatement.get("observed").getFirst();
		if (bounds.getLong("actors") == 0) {
			return onlyRow(answer.respond(startedAt), requested, (metric) -> null);
		}
		long first = bounds.getLong("first");
		ClickHouseRow instants = queryRunner.run(ActorDailySql.observedInstants(plan, answer.scan(), first,
			bounds.getLong("last"), ActorSql.settings(queryProperties))).getFirst();
		double firstSeen = plan.streamId() == null ? first : instants.getLong("first_seen_ms");
		double lastSeen = instants.getLong("last_seen_ms");
		return onlyRow(answer.respond(startedAt), requested,
			(metric) -> metric == ActorMetric.FIRST_SEEN ? firstSeen : lastSeen);
	}

	/**
	 * Reads the lifecycle of the plan's place as one series per metric over the window's days. Days before the scanned range
	 * and after the watermark stay null, and so does active time while nobody was on a stream that reports it.
	 */
	private QueryResponse lifecycleResponse(ActorAnswerCoverage answer, List<RequestedMetric> requested, long startedAt) {
		ActorPlan plan = answer.plan();
		ActorScan scan = answer.scan();
		ActorWindow window = plan.window();
		LocalDate firstDay = UtcDays.max(scan.firstDay(), scan.scanFrom());
		int offset = (int) (firstDay.toEpochDay() - window.firstDay().toEpochDay());
		int dayCount = (int) Math.max(0, scan.lastDay().toEpochDay() - firstDay.toEpochDay() + 1);
		List<Double[]> values = requested.stream().map((metric) -> new Double[(int) window.dayCount()]).toList();
		if (dayCount > 0) {
			long from = UtcDays.startMillis(firstDay);
			long horizon = scan.receiptUntil().toEpochMilli();
			PresenceReader.Lifecycle lifecycle = presenceReader.lifecycle(scan, plan.partitionValue(), plan.sessionSelection(),
				new PresenceWindow(from, Math.min(horizon, from + dayCount * UtcDays.DAY_MILLIS), horizon, from,
					UtcDays.DAY_MILLIS, dayCount));
			PresenceTimeline.Buckets days = lifecycle.timeline().buckets();
			for (int day = 0; day < dayCount; day++) {
				PresenceReader.TimeSpent spent = lifecycle.spent().get(firstDay.toEpochDay() + day);
				for (int index = 0; index < requested.size(); index++) {
					values.get(index)[offset + day] = lifecycleValue(requested.get(index).metric(), days, day, spent);
				}
			}
		}
		List<QuerySeries> series = new ArrayList<>(requested.size());
		for (int index = 0; index < requested.size(); index++) {
			series.add(new QuerySeries(requested.get(index).key(), Map.of(), Arrays.asList(values.get(index))));
		}
		return seriesResponse(answer, startedAt, series);
	}

	private static Double lifecycleValue(ActorMetric metric, PresenceTimeline.Buckets days, int day,
		PresenceReader.TimeSpent spent) {
		return switch (metric) {
			case CONNECTED_MS -> spent == null ? 0 : (double) spent.connectedMs();
			case ACTIVE_MS -> spent == null || !spent.measured() && spent.activeMs() == 0 ? null : (double) spent.activeMs();
			case CCU -> (double) days.levels()[day];
			case PCU -> (double) days.peaks()[day];
			default -> throw QueryErrors.invalid(metric.wireName() + " is not a lifecycle metric");
		};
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
	private static Double sessionValue(ActorCountReader.SessionTotals totals, ActorMetric metric) {
		return switch (metric) {
			case SESSIONS -> (double) totals.sessions();
			case SESSION_STARTERS -> (double) totals.starters();
			case SESSIONS_PER_ACTOR -> totals.starters() == 0 ? null : (double) totals.sessions() / totals.starters();
			case AVG_SESSION_MS -> totals.averageMs();
			case MEDIAN_SESSION_MS -> totals.medianMs();
			default -> throw QueryErrors.invalid(metric.wireName() + " is not a session total");
		};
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

	/**
	 * @return the days of the window, ascending
	 */
	private static List<LocalDate> days(ActorWindow window) {
		return window.firstDay().datesUntil(window.lastDay().plusDays(1)).toList();
	}

	/**
	 * Wraps series in the time-series response shape.
	 */
	private static QueryResponse seriesResponse(ActorAnswerCoverage answer, long startedAt, List<QuerySeries> series) {
		return answer.respond(startedAt).interval(DAY_INTERVAL).timestamps(days(answer.plan().window()).stream()
			.map((day) -> UtcDays.startOfDay(day).getEpochSecond()).toList()).series(series).build();
	}

	private static QueryResponse table(QueryResponseBuilder response, List<QueryColumn> columns, List<List<Object>> rows) {
		return response.columns(columns).rows(rows).totalRows((long) rows.size()).truncated(false).build();
	}

	/**
	 * Shapes the table of the metrics that are one row, with a column per requested metric.
	 */
	private static QueryResponse onlyRow(QueryResponseBuilder response, List<RequestedMetric> requested,
		Function<ActorMetric, Double> value) {
		List<QueryColumn> columns = new ArrayList<>();
		List<Object> cells = new ArrayList<>();
		for (RequestedMetric metric : requested) {
			columns.add(new QueryColumn(metric.key(), ColumnType.METRIC.wireName()));
			cells.add(value.apply(metric.metric()));
		}
		return table(response, columns, List.of(cells));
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
