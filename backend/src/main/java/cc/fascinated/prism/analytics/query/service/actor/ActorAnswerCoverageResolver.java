package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.CompiledActorQuery;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.actor.ActorCoverageResponse;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.function.Function;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Pins the actor snapshot for one answer and decides whether that answer can be computed yet, so every actor answer
 * reports the same status and coverage for the same data.
 */
@Service
public class ActorAnswerCoverageResolver {

	private final ActorSnapshotService actorSnapshotService;
	private final ActorDayBackfillService actorDayBackfillService;
	private final IngestProperties ingestProperties;
	private final QueryProperties queryProperties;
	private final Clock clock;

	/**
	 * Creates the resolver.
	 *
	 * @param actorSnapshotService    pins the kind's snapshot for one query
	 * @param actorDayBackfillService reports whether the retained history is complete
	 * @param ingestProperties        the lateness allowance of the ingest, which decides when a day is settled
	 * @param queryProperties         the query limits the compiler applies
	 * @param clock                   the clock that dates the backfill's retention
	 */
	public ActorAnswerCoverageResolver(ActorSnapshotService actorSnapshotService,
		ActorDayBackfillService actorDayBackfillService, IngestProperties ingestProperties,
		QueryProperties queryProperties, Clock clock) {
		this.actorSnapshotService = actorSnapshotService;
		this.actorDayBackfillService = actorDayBackfillService;
		this.ingestProperties = ingestProperties;
		this.queryProperties = queryProperties;
		this.clock = clock;
	}

	/**
	 * Resolves the coverage of an answer over the window.
	 *
	 * @param projectId the project the answer reads
	 * @param project   the project row, which gives its retention
	 * @param kindName  the actor kind the answer reads
	 * @param window    the window the answer covers
	 * @param planner   compiles the answer's plan from the rules of the pinned snapshot
	 * @return the plan, the coverage to report, what the answer can be computed from now, and its status
	 */
	public ActorAnswerCoverage resolve(UUID projectId, ProjectView project, String kindName, ActorWindow window,
		Function<ActorRules, ActorPlan> planner) {
		Instant windowStart = UtcDays.startOfDay(window.firstDay());
		Instant windowEnd = UtcDays.startOfDay(window.lastDay().plusDays(1));
		ActorSnapshotService.ActorSnapshot snapshot = this.actorSnapshotService.snapshot(projectId, kindName, windowStart,
			windowEnd);
		ActorPlan plan = planner.apply(snapshot.rules());
		ActorSnapshotService.SessionCoverage raw = snapshot.coverage();
		if (raw.builtAt() == null || raw.receiptUntil() == null || raw.historyFrom() == null) {
			ActorCoverageResponse coverage = ActorQueryService.coverageResponse(raw, null, snapshot.publishedRevision(),
				"building", List.of(), null, null, null);
			return new ActorAnswerCoverage(plan, coverage, raw, null, null, null, null, "building");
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
			return new ActorAnswerCoverage(plan, coverageResponse, raw, compiled, null, null, historyFrom, status);
		}
		ActorScan scan = compiled.scan();
		ActorCoverageResponse coverageResponse = ActorQueryService.coverageResponse(raw, coverage, scan, window, null, null,
			null);
		return new ActorAnswerCoverage(plan, coverageResponse, raw, compiled, coverage, scan, historyFrom, "ok");
	}

	/**
	 * The resolved coverage of one answer. The coverage and scan are null unless the answer can be computed now, and the
	 * status says why not otherwise.
	 *
	 * @param plan        the plan the planner compiled
	 * @param response    the coverage the answer reports
	 * @param raw         what the pinned snapshot holds
	 * @param compiled    the compiled query; null while the snapshot has no sessions to compile against
	 * @param coverage    the coverage the statement reads; null when the answer cannot be computed yet
	 * @param scan        the day bounds and pinned revision the statement reads; null when the answer cannot be computed yet
	 * @param historyFrom the first day of the snapshot's history; null while the snapshot has no sessions
	 * @param status      {@code ok}, or {@code building} or {@code partial} when the snapshot cannot answer yet
	 */
	public record ActorAnswerCoverage(ActorPlan plan, ActorCoverageResponse response,
		ActorSnapshotService.SessionCoverage raw, CompiledActorQuery compiled, ActorCoverage coverage, ActorScan scan,
		LocalDate historyFrom, String status) {

		/**
		 * @return whether the answer can be computed now
		 */
		public boolean ready() {
			return this.scan != null;
		}
	}
}
