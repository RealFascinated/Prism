package cc.fascinated.prism.analytics.query.service;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPartition;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.CompiledActorQuery;
import cc.fascinated.prism.analytics.query.compiler.actor.RetentionFilter;
import cc.fascinated.prism.analytics.query.compiler.actor.RetentionMatrixSpec;
import cc.fascinated.prism.analytics.query.compiler.actor.RetentionMatrixSql;
import cc.fascinated.prism.analytics.query.compiler.actor.RetentionPeriod;
import cc.fascinated.prism.analytics.query.compiler.actor.RetentionVariant;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.ActorCoverageResponse;
import cc.fascinated.prism.analytics.query.dto.CohortMatrix;
import cc.fascinated.prism.analytics.query.dto.CohortMatrixFilter;
import cc.fascinated.prism.analytics.query.dto.CohortMatrixRequest;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.ReturnInterval;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Answers the retention matrix and the average return interval of the actors source. Each answer reads one pinned
 * snapshot, and a value the data cannot give yet is null, never zero. The coverage of the snapshot travels with every
 * answer, as it does for the other actor measures.
 */
@Service
public class ActorRetentionService {

	/** The aggregation that answers the retention matrix, which the request describes in {@code cohort_matrix}. */
	public static final String RETENTION_CURVE = "retention_curve";

	/** The aggregation that answers the mean time between an actor's returns, in milliseconds. */
	public static final String AVERAGE_RETURN_INTERVAL = "average_return_interval";

	/**
	 * The smallest cohort reported when the request leaves {@code minimum_cohort} out. Segment comparisons use the same
	 * floor, so a group below it never shows a rate or a mean.
	 */
	public static final int DEFAULT_MINIMUM_COHORT = 20;

	/** The states a {@code dropped_off} filter may name. */
	private static final Set<String> DROPPED_STATES = Set.of("dropped", "stayed", "unknown");

	/** One UTC day in milliseconds, which converts the gap between an actor's active days into milliseconds. */
	private static final long DAY_MILLIS = 86_400_000L;

	private final ActorKindService actorKindService;
	private final ActorSnapshotService actorSnapshotService;
	private final ActorDayBackfillService actorDayBackfillService;
	private final PackRegistry packRegistry;
	private final QueryRunner queryRunner;
	private final QueryProperties queryProperties;
	private final IngestProperties ingestProperties;
	private final Clock clock;
	private final ServerScopeResolver serverScopeResolver;

	/**
	 * Creates the service.
	 *
	 * @param actorKindService        reads the enabled kinds and their rules
	 * @param actorSnapshotService    pins the kind's snapshot for one query
	 * @param actorDayBackfillService reports whether the retained history is complete
	 * @param packRegistry            supplies the project type's first-activity events
	 * @param queryRunner             runs the compiled statements
	 * @param queryProperties         the query limits
	 * @param ingestProperties        the lateness allowance of the ingest, which decides when an outcome is settled
	 * @param clock                   the clock that dates the backfill's retention
	 * @param serverScopeResolver     resolves a {@code server_scope} to its server and the names routed to it
	 */
	public ActorRetentionService(ActorKindService actorKindService, ActorSnapshotService actorSnapshotService,
		ActorDayBackfillService actorDayBackfillService, PackRegistry packRegistry, QueryRunner queryRunner,
		QueryProperties queryProperties, IngestProperties ingestProperties, Clock clock,
		ServerScopeResolver serverScopeResolver) {
		this.actorKindService = actorKindService;
		this.actorSnapshotService = actorSnapshotService;
		this.actorDayBackfillService = actorDayBackfillService;
		this.packRegistry = packRegistry;
		this.queryRunner = queryRunner;
		this.queryProperties = queryProperties;
		this.ingestProperties = ingestProperties;
		this.clock = clock;
		this.serverScopeResolver = serverScopeResolver;
	}

	/**
	 * Tells whether a request asks for one of this service's answers.
	 *
	 * @param request the query
	 * @return true for a request with {@code cohort_matrix} or one of the two aggregations
	 */
	public static boolean handles(QueryRequest request) {
		return request.cohortMatrix() != null
			|| RETENTION_CURVE.equals(request.aggregation())
			|| AVERAGE_RETURN_INTERVAL.equals(request.aggregation());
	}

	/**
	 * Runs a retention matrix or an average return interval for a project the caller may view.
	 *
	 * @param projectId the authorised project, from the access check; the only scope the query reads
	 * @param project   the project row, which gives its type and retention
	 * @param request   the query; {@code actor_kind} names the kind and the aggregation names the answer
	 * @return the answer, with the snapshot's coverage
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} for a request the kind or the limits
	 *                      cannot answer, 400 {@code unknown_actor_kind} when the project does not enable the kind, 503
	 *                      {@code query_unavailable} when ClickHouse cannot answer
	 */
	public QueryResponse query(UUID projectId, ProjectRow project, QueryRequest request) {
		long startedAt = System.nanoTime();
		String kindName = ActorQueryService.requireActorKind(request);
		rejectUnsupportedFields(request);
		ActorRules rules = this.actorKindService.resolve(projectId, List.of(kindName)).get(kindName);
		if (rules == null) {
			throw ActorQueryService.unknownActorKind();
		}
		boolean matrix = RETENTION_CURVE.equals(request.aggregation());
		if (!matrix && !AVERAGE_RETURN_INTERVAL.equals(request.aggregation())) {
			throw QueryErrors.invalid("aggregation must be retention_curve or average_return_interval");
		}
		if (matrix != (request.cohortMatrix() != null)) {
			throw QueryErrors.invalid(matrix
				? "retention_curve needs cohort_matrix"
				: "cohort_matrix applies to retention_curve only");
		}
		ActorWindow window = ActorQueryService.window(request);
		RetentionMatrixSpec spec = matrix ? parseSpec(request.cohortMatrix(), rules) : null;
		if (matrix) {
			checkCellBudget(spec, window);
		}
		ActorPartition partition = ActorPartitions.select(this.serverScopeResolver, projectId, rules, request);
		ActorPlan plan = ActorQueryCompiler.planActivity(projectId, this.packRegistry.require(project.getType()), rules,
			new ActorRequest(List.of(ActorMetric.COHORT_SIZE), null, partition, window, List.of(1), null, null),
			project.getRetentionDays(), this.queryProperties);

		Instant windowStart = UtcDays.startOfDay(window.firstDay());
		Instant windowEnd = UtcDays.startOfDay(window.lastDay().plusDays(1));
		ActorSnapshotService.ActorSnapshot snapshot = this.actorSnapshotService.snapshot(projectId, kindName, windowStart,
			windowEnd);
		ActorSnapshotService.SessionCoverage raw = snapshot.coverage();
		if (raw.builtAt() == null || raw.receiptUntil() == null || raw.historyFrom() == null) {
			ActorCoverageResponse coverage = ActorQueryService.coverageResponse(raw, null, snapshot.publishedRevision(),
				"building", List.of(), null, null, null);
			return emptyAnswer(matrix, spec, window, startedAt, coverage, "building", null);
		}
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC);
		boolean backfilled = !raw.fenced()
			&& this.actorDayBackfillService.isBackfilled(projectId, kindName, project.getRetentionDays(), today);
		LocalDate historyFrom = LocalDate.ofInstant(raw.historyFrom(), ZoneOffset.UTC);
		ActorCoverage coverage = new ActorCoverage(raw.receiptUntil(), historyFrom, backfilled,
			this.ingestProperties.maxTimestampAge(), snapshot.publishedRevision(), snapshot.publishedRulesRevision());
		CompiledActorQuery compiled = ActorQueryCompiler.compile(plan, coverage, this.queryProperties);
		if (compiled.building() || compiled.scan() == null) {
			String status = compiled.building() ? "building" : "partial";
			ActorCoverageResponse coverageResponse = ActorQueryService.coverageResponse(raw, coverage,
				snapshot.publishedRevision(), status, List.of(), null, null, null);
			return emptyAnswer(matrix, spec, window, startedAt, coverageResponse, status, historyFrom);
		}
		ActorScan scan = compiled.scan();
		ActorCoverageResponse coverageResponse = ActorQueryService.coverageResponse(raw, coverage, scan, window, null, null,
			null);
		QuerySettings settings = ClickHouseQuerySettings.guardrails(this.queryProperties.maxExecutionTime(),
			this.queryProperties.maxMemoryUsage(), this.queryProperties.maxRowsToRead());
		if (!matrix) {
			return averageReturnInterval(plan, scan, settings, window, startedAt, coverageResponse);
		}
		List<LocalDate> periodStarts = RetentionMatrixShaper.periodStarts(spec.period(),
			max(window.firstDay(), scan.scanFrom()), window.lastDay());
		if (periodStarts.isEmpty()) {
			return emptyAnswer(true, spec, window, startedAt, coverageResponse, "partial", historyFrom);
		}
		List<QueryRow> rows = this.queryRunner.run(RetentionMatrixSql.matrix(plan, scan, spec, periodStarts,
				this.ingestProperties.maxTimestampAge().toMillis(), settings)).stream()
			.<QueryRow>map(ClickHouseRow::new).toList();
		CohortMatrix cohortMatrix = RetentionMatrixShaper.shape(spec, periodStarts, rows, historyFrom, "ok");
		return response(window, startedAt, coverageResponse, cohortMatrix, null);
	}

	/**
	 * Runs the average return interval: the mean of the gaps between an actor's active days, averaged equally across the
	 * actors that returned.
	 */
	private QueryResponse averageReturnInterval(ActorPlan plan, ActorScan scan, QuerySettings settings, ActorWindow window,
		long startedAt, ActorCoverageResponse coverageResponse) {
		QueryRow row = this.queryRunner.run(RetentionMatrixSql.returnInterval(plan, scan, settings)).stream()
			.<QueryRow>map(ClickHouseRow::new).findFirst().orElseThrow();
		long returningActors = row.getLong("returning_actors");
		Double averageMillis = returningActors == 0 ? null : row.getDouble("mean_gap_days") * DAY_MILLIS;
		return response(window, startedAt, coverageResponse, null,
			new ReturnInterval("ok", averageMillis, returningActors));
	}

	/**
	 * Answers with no values, because the kind is still backfilling or no day has settled yet.
	 */
	private QueryResponse emptyAnswer(boolean matrix, RetentionMatrixSpec spec, ActorWindow window, long startedAt,
		ActorCoverageResponse coverage, String status, LocalDate historyFrom) {
		if (!matrix) {
			return response(window, startedAt, coverage, null, new ReturnInterval(status, null, 0));
		}
		return response(window, startedAt, coverage,
			RetentionMatrixShaper.shape(spec, List.of(), List.of(), historyFrom, status), null);
	}

	/**
	 * Builds the response. The matrix and the interval travel in their own fields; the series and table fields stay empty.
	 */
	private static QueryResponse response(ActorWindow window, long startedAt, ActorCoverageResponse coverage,
		CohortMatrix cohortMatrix, ReturnInterval returnInterval) {
		long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
		return new QueryResponse(UtcDays.startOfDay(window.firstDay()), UtcDays.startOfDay(window.lastDay().plusDays(1)),
			elapsedMs, null, null, null, null, null, null, null, null, null, coverage, null, cohortMatrix, returnInterval, null, null, null);
	}

	/**
	 * Checks the matrix's size before any read: its acquisition periods times its offsets times its groups must stay within
	 * the configured limit.
	 *
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the matrix is too large
	 */
	private void checkCellBudget(RetentionMatrixSpec spec, ActorWindow window) {
		long periodCount = RetentionMatrixShaper.periodStarts(spec.period(), window.firstDay(), window.lastDay()).size();
		long cellCount = RetentionMatrixSql.cellCount(spec, periodCount);
		if (cellCount > this.queryProperties.maxRetentionCells()) {
			throw QueryErrors.invalid("the matrix would cover " + cellCount + " cells, over its limit of "
				+ this.queryProperties.maxRetentionCells() + "; narrow the window, shorten the horizon or use a longer period");
		}
	}

	/**
	 * Checks the matrix request against the kind's split keys and the fixed period, variant and dropped-off states.
	 *
	 * @return the validated spec
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} for any value the request may not use
	 */
	private static RetentionMatrixSpec parseSpec(CohortMatrixRequest matrix, ActorRules rules) {
		RetentionPeriod period = RetentionPeriod.parse(matrix.period());
		RetentionVariant variant = RetentionVariant.parse(matrix.variant());
		Integer horizonDays = matrix.horizonDays();
		if (horizonDays == null || horizonDays < 1 || horizonDays > ActorQueryCompiler.MAX_HORIZON_DAYS) {
			throw QueryErrors.invalid("horizon_days must be integers from 1 to " + ActorQueryCompiler.MAX_HORIZON_DAYS);
		}
		int minimumCohort = matrix.minimumCohort() == null ? DEFAULT_MINIMUM_COHORT : matrix.minimumCohort();
		if (minimumCohort < 1) {
			throw QueryErrors.invalid("minimum_cohort must be at least 1");
		}
		List<String> splitKeys = rules.splits() == null ? List.of() : rules.splits();
		String split = matrix.split();
		if (split != null && !RetentionMatrixSql.DROPPED_OFF.equals(split) && !splitKeys.contains(split)) {
			throw QueryErrors.invalid("split must be one of this actor kind's split keys or dropped_off");
		}
		Set<String> allowedKeys = new HashSet<>(splitKeys);
		allowedKeys.add(RetentionMatrixSql.DROPPED_OFF);
		List<CohortMatrixFilter> requestedFilters = matrix.filters() == null ? List.of() : matrix.filters();
		Set<String> seenKeys = new HashSet<>();
		List<RetentionFilter> filters = new ArrayList<>();
		for (CohortMatrixFilter filter : requestedFilters) {
			if (filter == null || filter.key() == null || !allowedKeys.contains(filter.key())) {
				throw QueryErrors.invalid("filters must name one of the split keys or dropped_off");
			}
			if (!seenKeys.add(filter.key())) {
				throw QueryErrors.invalid("each filter key may be given once");
			}
			if (filter.value() == null || filter.value().isBlank()) {
				throw QueryErrors.invalid("filter values must not be blank");
			}
			if (RetentionMatrixSql.DROPPED_OFF.equals(filter.key()) && !DROPPED_STATES.contains(filter.value())) {
				throw QueryErrors.invalid("dropped_off filters must be dropped, stayed or unknown");
			}
			filters.add(new RetentionFilter(filter.key(), filter.value()));
		}
		return new RetentionMatrixSpec(period, variant, horizonDays, minimumCohort, split, List.copyOf(filters));
	}

	/**
	 * Rejects every field the retention answers do not take. Their inputs are the window, the kind and the matrix.
	 *
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} naming the first field not accepted
	 */
	private static void rejectUnsupportedFields(QueryRequest request) {
		Map<String, Boolean> unsupported = new LinkedHashMap<>();
		unsupported.put("event_name", request.eventName() != null);
		unsupported.put("metric", request.metric() != null);
		unsupported.put("metrics", request.metrics() != null && !request.metrics().isEmpty());
		unsupported.put("property", request.property() != null);
		unsupported.put("group_by", request.groupBy() != null && !request.groupBy().isEmpty());
		unsupported.put("inner", request.inner() != null);
		unsupported.put("cohort", request.cohort() != null);
		unsupported.put("per", request.per() != null);
		unsupported.put("value_buckets", request.valueBuckets() != null);
		unsupported.put("order_by", request.orderBy() != null);
		unsupported.put("limit", request.limit() != null);
		unsupported.put("min_interval", request.minInterval() != null);
		unsupported.put("interval", request.interval() != null);
		unsupported.put("stream", request.stream() != null);
		unsupported.put("filters", request.filters() != null && !request.filters().isEmpty());
		unsupported.put("horizon_days", request.horizonDays() != null && !request.horizonDays().isEmpty());
		unsupported.put("acquisition_dimension", request.acquisitionDimension() != null);
		unsupported.put("acquisition_value", request.acquisitionValue() != null);
		unsupported.put("presence", request.presence() != null);
		for (Map.Entry<String, Boolean> entry : unsupported.entrySet()) {
			if (entry.getValue()) {
				throw QueryErrors.invalid(entry.getKey() + " is not available with retention answers");
			}
		}
	}

	private static LocalDate max(LocalDate first, LocalDate second) {
		return first.isAfter(second) ? first : second;
	}
}
