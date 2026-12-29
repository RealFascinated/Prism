package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.tile.DocumentTiles;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.PresenceWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.RetentionMatrixSql;
import cc.fascinated.prism.analytics.query.compiler.actor.session.ActorDistributionMeasure;
import cc.fascinated.prism.analytics.query.compiler.actor.session.ActorDistributionSql;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.activity.ActivityGridCell;
import cc.fascinated.prism.analytics.query.dto.actor.ActorDistribution;
import cc.fascinated.prism.analytics.query.service.actor.ActorAnswerCoverageResolver.ActorAnswerCoverage;
import cc.fascinated.prism.analytics.query.service.actor.ActorRequestFields.Field;
import cc.fascinated.prism.analytics.query.service.execution.QueryRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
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
	private final QueryRunner queryRunner;
	private final PresenceReader presenceReader;
	private final ActorCountReader countReader;
	private final QueryProperties queryProperties;
	private final ActorAnswerCoverageResolver coverageResolver;

	/**
	 * Creates the service.
	 *
	 * @param actorKindService  reads the enabled kinds and their rules
	 * @param queryRunner       runs the compiled statements
	 * @param presenceReader    reads how many actors were connected when
	 * @param countReader       reads what is counted over all actors
	 * @param queryProperties   the query limits
	 * @param coverageResolver  pins the actor snapshot and reports the answer's coverage
	 */
	public ActorDistributionService(ActorKindService actorKindService, QueryRunner queryRunner,
		PresenceReader presenceReader, ActorCountReader countReader, QueryProperties queryProperties,
		ActorAnswerCoverageResolver coverageResolver) {
		this.actorKindService = actorKindService;
		this.queryRunner = queryRunner;
		this.presenceReader = presenceReader;
		this.countReader = countReader;
		this.queryProperties = queryProperties;
		this.coverageResolver = coverageResolver;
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
		actorKindService.require(projectId, kindName);
		ActorWindow window = ActorQueryService.window(request);
		ActorRequestFields.requireSpan(window, queryProperties.maxDistributionDays(), "a distribution");
		ActorAnswerCoverage answer = this.coverageResolver.resolve(project, kindName, window, ActorMetric.SESSIONS,
			request.stream(), request);
		ActorDistribution distribution;
		if (!answer.ready()) {
			distribution = emptyDistribution(measure, answer.status());
		} else {
			distribution = switch (measure) {
				case ACTIVITY_GRID -> new ActorDistribution(measure.wireName(), "ok", null, null, null, null, null, null, null,
					null, null, grid(answer));
				case FIRST_SESSION_MS_BUCKETS, EARLY_DROPOFF ->
					firstSessions(measure, this.countReader.firstSessions(answer.plan(), answer.scan()));
				default -> shape(measure, this.queryRunner.run(ActorDistributionSql.statement(measure, eventName, answer.plan(),
					answer.scan(), ActorSql.settings(this.queryProperties))).getFirst());
			};
		}
		return answer.respond(startedAt).distribution(distribution).build();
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
	 * Shapes the statement's row of counts into the distribution.
	 *
	 * @return the answer with status {@code ok}
	 */
	private static ActorDistribution shape(ActorDistributionMeasure measure, QueryRow row) {
		List<Long> counts = null;
		if (!measure.edges().isEmpty()) {
			counts = new ArrayList<>(measure.edges().size());
			for (int index = 0; index < measure.edges().size(); index++) {
				counts.add(row.getLong("bucket_" + index));
			}
		}
		Long eligible = row.hasValue("eligible") ? row.getLong("eligible") : null;
		return new ActorDistribution(measure.wireName(), "ok", measure.edges().isEmpty() ? null : measure.edges(), counts,
			eligible, row.hasValue("censored") ? row.getLong("censored") : null,
			row.hasValue("estimated") ? row.getLong("estimated") : null,
			row.hasValue("pending") ? row.getLong("pending") : null,
			row.hasValue("no_second") ? row.getLong("no_second") : null, null, null, null);
	}

	/**
	 * Shapes the first sessions into the distribution of their lengths, or into how many of them ended early.
	 *
	 * @return the answer with status {@code ok}
	 */
	private static ActorDistribution firstSessions(ActorDistributionMeasure measure, ActorCountReader.FirstSessions first) {
		long eligible = Arrays.stream(first.buckets()).sum();
		if (measure == ActorDistributionMeasure.FIRST_SESSION_MS_BUCKETS) {
			return new ActorDistribution(measure.wireName(), "ok", measure.edges(), Arrays.stream(first.buckets()).boxed().toList(),
				eligible, first.censored(), first.estimated(), first.open(), null, null, null, null);
		}
		long dropped = 0;
		for (int bucket = 0; DocumentTiles.FIRST_SESSION_EDGES.get(bucket) < RetentionMatrixSql.DROPPED_OFF_MILLIS; bucket++) {
			dropped += first.buckets()[bucket];
		}
		return new ActorDistribution(measure.wireName(), "ok", null, null, eligible, first.censored(), first.estimated(),
			first.open(), null, dropped, eligible == 0 ? null : (double) dropped / eligible, null);
	}

	/**
	 * Averages how many actors were connected during each hour of the week, over the hours of the window that lie wholly
	 * inside the known history. An hour of the week with none has a null average.
	 */
	private List<ActivityGridCell> grid(ActorAnswerCoverage answer) {
		ActorPlan plan = answer.plan();
		ActorScan scan = answer.scan();
		long horizon = scan.receiptUntil().toEpochMilli();
		long from = Math.max(UtcDays.startMillis(UtcDays.max(scan.firstDay(), scan.scanFrom())),
			answer.raw().historyFrom().toEpochMilli());
		long to = Math.min(UtcDays.startMillis(scan.lastDay().plusDays(1)), horizon);
		long firstHour = Math.ceilDiv(from, UtcDays.HOUR_MILLIS);
		int hourCount = (int) Math.max(0, Math.floorDiv(to, UtcDays.HOUR_MILLIS) - firstHour);
		long firstMillis = firstHour * UtcDays.HOUR_MILLIS;
		PresenceWindow window = new PresenceWindow(firstMillis, firstMillis + hourCount * UtcDays.HOUR_MILLIS, horizon,
			firstMillis, UtcDays.HOUR_MILLIS, hourCount);
		Map<Long, Long> actorsByHour = this.presenceReader.actorsByHour(scan, plan.partitionValue(),
			plan.sessionSelection(), window);
		long[] observedHours = new long[WEEKDAYS * HOURS];
		long[] actorHours = new long[WEEKDAYS * HOURS];
		for (long hour = firstHour; hour < firstHour + hourCount; hour++) {
			int weekday = LocalDate.ofEpochDay(Math.floorDiv(hour, HOURS)).getDayOfWeek().getValue() - 1;
			int cell = weekday * HOURS + Math.floorMod(hour, HOURS);
			observedHours[cell]++;
			actorHours[cell] += actorsByHour.getOrDefault(hour, 0L);
		}
		List<ActivityGridCell> cells = new ArrayList<>(observedHours.length);
		for (int cell = 0; cell < observedHours.length; cell++) {
			cells.add(new ActivityGridCell(cell / HOURS + 1, cell % HOURS, observedHours[cell],
				observedHours[cell] == 0 ? null : (double) actorHours[cell] / observedHours[cell]));
		}
		return cells;
	}

	/**
	 * @return an answer with its status and the measure's edges, and no counts
	 */
	private static ActorDistribution emptyDistribution(ActorDistributionMeasure measure, String status) {
		return new ActorDistribution(measure.wireName(), status, measure.edges().isEmpty() ? null : measure.edges(), null,
			null, null, null, null, null, null, null, null);
	}

	/**
	 * Rejects every field a distribution does not take. Its inputs are the window, the kind, the measure, the optional stream
	 * and the optional partition filter.
	 *
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} naming the first field not accepted
	 */
	static void rejectUnsupportedFields(QueryRequest request) {
		ActorRequestFields.rejectAllExcept(request, "distributions", EnumSet.of(
			Field.STREAM, Field.FILTERS, Field.DISTRIBUTION, Field.SAMPLE, Field.DIFFERENCE));
	}
}
