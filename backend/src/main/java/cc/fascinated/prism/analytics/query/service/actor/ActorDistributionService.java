package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.session.ActorDistributionMeasure;
import cc.fascinated.prism.analytics.query.compiler.actor.session.ActorDistributionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.activity.ActivityGridCell;
import cc.fascinated.prism.analytics.query.dto.actor.ActorCoverageResponse;
import cc.fascinated.prism.analytics.query.dto.actor.ActorDistribution;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import cc.fascinated.prism.analytics.query.service.execution.QueryRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import com.clickhouse.client.api.query.QuerySettings;
import java.util.ArrayList;
import java.util.HashMap;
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
	private final PackRegistry packRegistry;
	private final QueryRunner queryRunner;
	private final QueryProperties queryProperties;
	private final ActorAnswerCoverageResolver coverageResolver;
	private final ServerScopeResolver serverScopeResolver;

	/**
	 * Creates the service.
	 *
	 * @param actorKindService  reads the enabled kinds and their rules
	 * @param packRegistry      supplies the project type's packs
	 * @param queryRunner       runs the compiled statements
	 * @param queryProperties   the query limits
	 * @param coverageResolver  pins the actor snapshot and reports the answer's coverage
	 * @param serverScopeResolver resolves a {@code server_scope} to its server and the names routed to it
	 */
	public ActorDistributionService(ActorKindService actorKindService, PackRegistry packRegistry,
		QueryRunner queryRunner, QueryProperties queryProperties, ActorAnswerCoverageResolver coverageResolver,
		ServerScopeResolver serverScopeResolver) {
		this.actorKindService = actorKindService;
		this.packRegistry = packRegistry;
		this.queryRunner = queryRunner;
		this.queryProperties = queryProperties;
		this.coverageResolver = coverageResolver;
		this.serverScopeResolver = serverScopeResolver;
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
	public QueryResponse query(UUID projectId, ProjectView project, QueryRequest request) {
		long startedAt = System.nanoTime();
		String kindName = ActorQueryService.requireActorKind(request);
		rejectUnsupportedFields(request);
		ActorDistributionMeasure measure = WireNamed.parse(ActorDistributionMeasure.class,
			request.distribution().measure(), "distribution.measure");
		String eventName = eventName(measure, request.distribution().eventName());
		ActorRules rules = actorKindService.require(projectId, kindName);
		ActorWindow window = ActorQueryService.window(request);
		if (window.dayCount() > queryProperties.maxDistributionDays()) {
			throw QueryErrors.invalid("a distribution may span at most " + queryProperties.maxDistributionDays()
				+ " days; narrow the window");
		}
		ActorPlan plan = ActorQueryCompiler.plan(projectId, packRegistry.require(project.getType()), rules,
			new ActorRequest(List.of(ActorMetric.SESSIONS), request.stream(),
				ActorPartitions.select(this.serverScopeResolver, projectId, rules, request), window, List.of(), null, null),
			project.getRetentionDays(), queryProperties);

		ActorAnswerCoverageResolver.ActorAnswerCoverage answer = this.coverageResolver.resolve(projectId, project, kindName,
			window, plan);
		if (!answer.ready()) {
			return response(window, startedAt, answer.response(), emptyDistribution(measure, answer.status()));
		}
		ActorScan scan = answer.scan();
		QuerySettings settings = ClickHouseQuerySettings.guardrails(this.queryProperties);
		ActorStatement statement = ActorDistributionSql.statement(measure, eventName, plan, scan, answer.coverage(),
			settings);
		QueryResult<ClickHouseRow> rows = this.queryRunner.run(statement);
		return response(window, startedAt, answer.response(), shape(measure, rows));
	}

	/**
	 * Reads the event a measure counts. The event measures need one and the session measures take none.
	 *
	 * @param measure   the distribution the request asks for
	 * @param eventName the event the request names, or {@code null}
	 * @return the event name for an event measure, {@code null} otherwise
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the event is missing for an
	 *                      event measure, or given to a measure that counts no event
	 */
	private static String eventName(ActorDistributionMeasure measure, String eventName) {
		if (!measure.perEvent()) {
			if (eventName != null) {
				throw QueryErrors.invalid("distribution.event_name applies to event_count_per_actor_buckets and "
					+ "event_streak_days_buckets only");
			}
			return null;
		}
		return ActorQueryCompiler.requireEventName("distribution.event_name", eventName);
	}

	/**
	 * Shapes the statement's rows into the distribution. A duration measure reads one row of counts; the grid reads one
	 * row per observed weekday and hour and fills the rest of the week with cells that were not observed.
	 *
	 * @return the answer with status {@code ok}
	 */
	private static ActorDistribution shape(ActorDistributionMeasure measure, QueryResult<ClickHouseRow> rows) {
		if (measure == ActorDistributionMeasure.ACTIVITY_GRID) {
			return new ActorDistribution(measure.wireName(), "ok", null, null, null, null, null, null, null, null, null,
				grid(rows));
		}
		QueryRow row = rows.getFirst();
		List<Long> counts = null;
		if (!measure.edges().isEmpty()) {
			counts = new ArrayList<>(measure.edges().size());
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
	private static List<ActivityGridCell> grid(QueryResult<ClickHouseRow> rows) {
		int weekdayIndex = rows.column("weekday_index");
		int hourOfDay = rows.column("hour_of_day");
		int observedHoursColumn = rows.column("observed_hours");
		int activeActorHours = rows.column("active_actor_hours");
		Map<Integer, QueryRow> rowsByCell = HashMap.newHashMap(rows.size());
		for (QueryRow row : rows) {
			rowsByCell.put(cellKey((int) row.getLong(weekdayIndex), (int) row.getLong(hourOfDay)), row);
		}
		List<ActivityGridCell> cells = new ArrayList<>(WEEKDAYS * HOURS);
		for (int weekday = 1; weekday <= WEEKDAYS; weekday++) {
			for (int hour = 0; hour < HOURS; hour++) {
				QueryRow row = rowsByCell.get(cellKey(weekday, hour));
				long observedHours = row == null ? 0 : row.getLong(observedHoursColumn);
				Double averageActors = observedHours == 0 ? null
					: (double) row.getLong(activeActorHours) / observedHours;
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
			elapsedMs, null, null, null, null, null, null, null, null, null, coverage, null, null, null, distribution, null, null, null);
	}

	/**
	 * Rejects every field a distribution does not take. Its inputs are the window, the kind, the measure, the optional stream
	 * and the optional partition filter.
	 *
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} naming the first field not accepted
	 */
	static void rejectUnsupportedFields(QueryRequest request) {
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
		ActorRequestFields.rejectUnsupported(unsupported, "distributions");
	}
}
