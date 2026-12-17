package cc.fascinated.prism.analytics.query.service;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorDistributionMeasure;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorDistributionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.CompiledActorQuery;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.WireNamed;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.ActivityGridCell;
import cc.fascinated.prism.analytics.query.dto.ActorCoverageResponse;
import cc.fascinated.prism.analytics.query.dto.ActorDistribution;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Answers the session distributions of the actors source: first-session lengths, early drop-off, the gap to the second
 * session, playtime and the weekday and hour activity grid. Each answer reads one pinned snapshot and carries its coverage.
 * A value the data cannot give yet is null, never zero.
 */
@Service
public class ActorDistributionService {

	/** The seven weekdays of the activity grid, ISO numbered. */
	private static final int WEEKDAYS = 7;

	/** The hours of the activity grid. */
	private static final int HOURS = 24;

	private final ActorKindService actorKindService;
	private final ActorSnapshotService actorSnapshotService;
	private final ActorDayBackfillService actorDayBackfillService;
	private final PackRegistry packRegistry;
	private final QueryRunner queryRunner;
	private final QueryProperties queryProperties;
	private final IngestProperties ingestProperties;
	private final Clock clock;

	/**
	 * Creates the service.
	 *
	 * @param actorKindService        reads the enabled kinds and their rules
	 * @param actorSnapshotService    pins the kind's snapshot for one query
	 * @param actorDayBackfillService reports whether the retained history is complete
	 * @param packRegistry            supplies the project type's packs
	 * @param queryRunner             runs the compiled statements
	 * @param queryProperties         the query limits
	 * @param ingestProperties        the lateness allowance of the ingest, which decides when a day is settled
	 * @param clock                   the clock that dates the backfill's retention
	 */
	public ActorDistributionService(ActorKindService actorKindService, ActorSnapshotService actorSnapshotService,
		ActorDayBackfillService actorDayBackfillService, PackRegistry packRegistry, QueryRunner queryRunner,
		QueryProperties queryProperties, IngestProperties ingestProperties, Clock clock) {
		this.actorKindService = actorKindService;
		this.actorSnapshotService = actorSnapshotService;
		this.actorDayBackfillService = actorDayBackfillService;
		this.packRegistry = packRegistry;
		this.queryRunner = queryRunner;
		this.queryProperties = queryProperties;
		this.ingestProperties = ingestProperties;
		this.clock = clock;
	}

	/**
	 * Tells whether a request asks for a distribution.
	 *
	 * @param request the query
	 * @return true for a request with a {@code distribution} object
	 */
	public static boolean handles(QueryRequest request) {
		return request.distribution() != null;
	}

	/**
	 * Computes a distribution for a project the caller may view.
	 *
	 * @param projectId the authorised project, from the access check; the only scope the query reads
	 * @param project   the project row, which gives its type and retention
	 * @param request   the query; {@code actor_kind} names the kind, {@code distribution} the measure, and {@code stream} and
	 *                  a partition filter narrow the sessions
	 * @return the distribution, with the snapshot's coverage
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} for a request the measure, the kind
	 *                      or the limits cannot answer, 400 {@code unknown_actor_kind} when the project does not enable the
	 *                      kind, 503 {@code query_unavailable} when ClickHouse cannot answer
	 */
	public QueryResponse query(UUID projectId, ProjectRow project, QueryRequest request) {
		long startedAt = System.nanoTime();
		String kindName = ActorQueryService.requireActorKind(request);
		rejectUnsupportedFields(request);
		ActorDistributionMeasure measure = WireNamed.parse(ActorDistributionMeasure.class,
			request.distribution().measure(), "distribution.measure");
		ActorRules rules = actorKindService.resolve(projectId, List.of(kindName)).get(kindName);
		if (rules == null) {
			throw ActorQueryService.unknownActorKind();
		}
		ActorWindow window = ActorQueryService.window(request);
		if (window.dayCount() > queryProperties.maxDistributionDays()) {
			throw QueryErrors.invalid("a distribution may span at most " + queryProperties.maxDistributionDays()
				+ " days; narrow the window");
		}
		ActorPlan plan = ActorQueryCompiler.plan(projectId, packRegistry.require(project.getType()), rules,
			new ActorRequest(List.of(ActorMetric.SESSIONS), request.stream(),
				ActorQueryService.partitionValue(rules, request.filters()), window, List.of(), null, null),
			project.getRetentionDays(), queryProperties);

		Instant windowStart = UtcDays.startOfDay(window.firstDay());
		Instant windowEnd = UtcDays.startOfDay(window.lastDay().plusDays(1));
		ActorSnapshotService.ActorSnapshot snapshot = actorSnapshotService.snapshot(projectId, kindName, windowStart,
			windowEnd);
		ActorSnapshotService.SessionCoverage raw = snapshot.coverage();
		if (raw.builtAt() == null || raw.receiptUntil() == null || raw.historyFrom() == null) {
			ActorCoverageResponse coverage = ActorQueryService.coverageResponse(raw, null, snapshot.publishedRevision(),
				"building", List.of(), null, null, null);
			return response(window, startedAt, coverage, emptyDistribution(measure, "building"));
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
			return response(window, startedAt, coverageResponse, emptyDistribution(measure, status));
		}

		ActorScan scan = compiled.scan();
		ActorCoverageResponse coverageResponse = ActorQueryService.coverageResponse(raw, coverage, scan, window, null, null,
			null);
		QuerySettings settings = ClickHouseQuerySettings.guardrails(this.queryProperties.maxExecutionTime(),
			this.queryProperties.maxMemoryUsage(), this.queryProperties.maxRowsToRead());
		ActorStatement statement = ActorDistributionSql.statement(measure, plan, scan, coverage, settings);
		List<QueryRow> rows = this.queryRunner.run(statement).stream().<QueryRow>map(ClickHouseRow::new).toList();
		return response(window, startedAt, coverageResponse, shape(measure, rows));
	}

	/**
	 * Shapes the statement's rows into the distribution. A duration measure reads one row of counts; the grid reads one
	 * row per observed weekday and hour and fills the rest of the week with cells that were not observed.
	 *
	 * @return the answer with status {@code ok}
	 */
	private static ActorDistribution shape(ActorDistributionMeasure measure, List<QueryRow> rows) {
		if (measure == ActorDistributionMeasure.ACTIVITY_GRID) {
			return new ActorDistribution(measure.wireName(), "ok", null, null, null, null, null, null, null, null, null,
				grid(rows));
		}
		QueryRow row = rows.getFirst();
		List<Long> counts = null;
		if (!measure.edges().isEmpty()) {
			counts = new ArrayList<>();
			for (int index = 0; index < measure.edges().size(); index++) {
				counts.add(row.getLong("bucket_" + index));
			}
		}
		Long eligible = row.hasValue("eligible") ? row.getLong("eligible") : null;
		Long dropped = row.hasValue("dropped") ? row.getLong("dropped") : null;
		Double earlyDropoffRate = dropped == null || eligible == null || eligible == 0 ? null
			: (double) dropped / eligible;
		return new ActorDistribution(measure.wireName(), "ok", measure.edges().isEmpty() ? null : measure.edges(), counts,
			eligible, row.hasValue("censored") ? row.getLong("censored") : null,
			row.hasValue("estimated") ? row.getLong("estimated") : null,
			row.hasValue("pending") ? row.getLong("pending") : null,
			row.hasValue("no_second") ? row.getLong("no_second") : null, dropped, earlyDropoffRate, null);
	}

	/**
	 * Builds the full weekday and hour grid. An hour with no observed cell has a null average.
	 */
	private static List<ActivityGridCell> grid(List<QueryRow> rows) {
		Map<Integer, QueryRow> rowsByCell = new LinkedHashMap<>();
		for (QueryRow row : rows) {
			rowsByCell.put(cellKey((int) row.getLong("weekday_index"), (int) row.getLong("hour_of_day")), row);
		}
		List<ActivityGridCell> cells = new ArrayList<>();
		for (int weekday = 1; weekday <= WEEKDAYS; weekday++) {
			for (int hour = 0; hour < HOURS; hour++) {
				QueryRow row = rowsByCell.get(cellKey(weekday, hour));
				long observedHours = row == null ? 0 : row.getLong("observed_hours");
				Double averageActors = observedHours == 0 ? null
					: (double) row.getLong("active_actor_hours") / observedHours;
				cells.add(new ActivityGridCell(weekday, hour, observedHours, averageActors));
			}
		}
		return cells;
	}

	private static int cellKey(int weekday, int hour) {
		return weekday * HOURS + hour;
	}

	/**
	 * @return an answer with its status and the measure's edges, and no counts
	 */
	private static ActorDistribution emptyDistribution(ActorDistributionMeasure measure, String status) {
		return new ActorDistribution(measure.wireName(), status, measure.edges().isEmpty() ? null : measure.edges(), null,
			null, null, null, null, null, null, null, null);
	}

	/**
	 * Builds the response. The distribution travels in its own field; the series and table fields stay empty.
	 */
	private static QueryResponse response(ActorWindow window, long startedAt, ActorCoverageResponse coverage,
		ActorDistribution distribution) {
		long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
		return new QueryResponse(UtcDays.startOfDay(window.firstDay()), UtcDays.startOfDay(window.lastDay().plusDays(1)),
			elapsedMs, null, null, null, null, null, null, null, null, null, coverage, null, null, null, distribution);
	}

	/**
	 * Rejects every field a distribution does not take. Its inputs are the window, the kind, the measure, the optional stream
	 * and the optional partition filter.
	 *
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} naming the first field not accepted
	 */
	private static void rejectUnsupportedFields(QueryRequest request) {
		Map<String, Boolean> unsupported = new LinkedHashMap<>();
		unsupported.put("aggregation", request.aggregation() != null);
		unsupported.put("metric", request.metric() != null);
		unsupported.put("metrics", request.metrics() != null && !request.metrics().isEmpty());
		unsupported.put("event_name", request.eventName() != null);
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
		unsupported.put("horizon_days", request.horizonDays() != null && !request.horizonDays().isEmpty());
		unsupported.put("acquisition_dimension", request.acquisitionDimension() != null);
		unsupported.put("acquisition_value", request.acquisitionValue() != null);
		unsupported.put("presence", request.presence() != null);
		unsupported.put("cohort_matrix", request.cohortMatrix() != null);
		for (Map.Entry<String, Boolean> entry : unsupported.entrySet()) {
			if (entry.getValue()) {
				throw QueryErrors.invalid(entry.getKey() + " is not available with distributions");
			}
		}
	}
}
