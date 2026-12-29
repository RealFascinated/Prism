package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.CompiledActorQuery;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.QueryResponse.QueryResponseBuilder;
import cc.fascinated.prism.analytics.query.dto.actor.ActorCoverageResponse;
import cc.fascinated.prism.analytics.query.dto.actor.ActorCoverageResponse.ActorCoverageGap;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Service;

/**
 * Pins the actor snapshot for one answer and decides whether that answer can be computed yet, so every actor answer
 * reports the same status and coverage for the same data.
 */
@Service
public class ActorAnswerCoverageResolver {

	private final ActorSnapshotService actorSnapshotService;
	private final PackRegistry packRegistry;
	private final ServerScopeResolver serverScopeResolver;
	private final IngestProperties ingestProperties;
	private final QueryProperties queryProperties;

	/**
	 * Creates the resolver.
	 *
	 * @param actorSnapshotService    pins the kind's snapshot for one query
	 * @param packRegistry            supplies the project type's pack, which a plan is checked against
	 * @param serverScopeResolver     resolves a {@code server_scope} to its server and the names routed to it
	 * @param ingestProperties        the lateness allowance of the ingest, which decides when a day is settled
	 * @param queryProperties         the query limits the compiler applies
	 */
	public ActorAnswerCoverageResolver(ActorSnapshotService actorSnapshotService, PackRegistry packRegistry,
		ServerScopeResolver serverScopeResolver, IngestProperties ingestProperties, QueryProperties queryProperties) {
		this.actorSnapshotService = actorSnapshotService;
		this.packRegistry = packRegistry;
		this.serverScopeResolver = serverScopeResolver;
		this.ingestProperties = ingestProperties;
		this.queryProperties = queryProperties;
	}

	/**
	 * Resolves the coverage of an answer over the actors of the partition a request selects.
	 *
	 * @param project  the project the answer reads
	 * @param kindName the actor kind the answer reads
	 * @param window   the window the answer covers
	 * @param metric   the metric whose shape of plan the answer reads through
	 * @param streamId the stream to narrow the sessions to, or {@code null} for every stream
	 * @param request  the query, which selects the partition
	 * @return the plan, the coverage to report, what the answer can be computed from now, and its status
	 */
	ActorAnswerCoverage resolve(ProjectView project, String kindName, ActorWindow window, ActorMetric metric,
		String streamId, QueryRequest request) {
		UUID projectId = project.getId();
		return this.resolve(projectId, kindName, window, (rules) -> ActorQueryCompiler.plan(projectId,
			this.packRegistry.require(project.getType()), rules, new ActorRequest(List.of(metric), streamId,
				ActorPartitions.select(this.serverScopeResolver, projectId, rules, request), window, List.of(), null, null),
			project.getRetentionDays(), this.queryProperties));
	}

	/**
	 * Resolves the coverage of an answer over the window.
	 *
	 * @param projectId the project the answer reads
	 * @param kindName  the actor kind the answer reads
	 * @param window    the window the answer covers
	 * @param planner   compiles the answer's plan from the rules of the pinned snapshot
	 * @return the plan, the coverage to report, what the answer can be computed from now, and its status
	 */
	public ActorAnswerCoverage resolve(UUID projectId, String kindName, ActorWindow window,
		Function<ActorRules, ActorPlan> planner) {
		Instant windowStart = UtcDays.startOfDay(window.firstDay());
		Instant windowEnd = UtcDays.startOfDay(window.lastDay().plusDays(1));
		ActorSnapshotService.ActorSnapshot snapshot = this.actorSnapshotService.snapshot(projectId, kindName);
		ActorPlan plan = planner.apply(snapshot.rules());
		ActorSnapshotService.SessionCoverage raw = snapshot.coverage();
		if (!raw.isBuilt()) {
			return new ActorAnswerCoverage(plan, response(raw, null, snapshot.pins().revision(), "building", List.of()), raw,
				null, null, "building");
		}
		LocalDate historyFrom = LocalDate.ofInstant(raw.historyFrom(), ZoneOffset.UTC);
		ActorCoverage coverage = new ActorCoverage(raw.receiptUntil(), historyFrom, raw.fenced(),
			this.ingestProperties.maxTimestampAge(), snapshot.pins());
		CompiledActorQuery compiled = ActorQueryCompiler.compile(plan, coverage, this.queryProperties);
		ActorScan scan = compiled.scan();
		if (scan == null) {
			String status = compiled.building() ? "building" : "partial";
			return new ActorAnswerCoverage(plan, response(raw, coverage, snapshot.pins().revision(), status, List.of()), raw,
				compiled, historyFrom, status);
		}
		List<ActorCoverageGap> gaps = window.firstDay().isBefore(scan.scanFrom())
			? List.of(new ActorCoverageGap(window.firstDay(), UtcDays.min(scan.scanFrom(), window.lastDay().plusDays(1))))
			: List.of();
		String coverageStatus = gaps.isEmpty() && !scan.lastDay().isBefore(window.lastDay()) ? "ready" : "partial";
		return new ActorAnswerCoverage(plan, response(raw, coverage, snapshot.pins().revision(), coverageStatus, gaps), raw,
			compiled, historyFrom, "ok");
	}

	private static ActorCoverageResponse response(ActorSnapshotService.SessionCoverage raw, ActorCoverage coverage,
		long revision, String status, List<ActorCoverageGap> gaps) {
		return new ActorCoverageResponse(raw.historyFrom(), raw.receiptUntil(), raw.builtAt(),
			coverage == null ? null : coverage.settledThrough(), coverage == null ? null : coverage.provisionalFrom(),
			revision, status, gaps, null, null, null);
	}

	/**
	 * The resolved coverage of one answer.
	 *
	 * @param plan        the plan the planner compiled
	 * @param response    the coverage the answer reports
	 * @param raw         what the pinned snapshot holds
	 * @param compiled    the compiled query; null while the snapshot has no sessions to compile against
	 * @param historyFrom the first day of the snapshot's history; null while the snapshot has no sessions
	 * @param status      {@code ok}, or {@code building} or {@code partial} when the snapshot cannot answer yet
	 */
	public record ActorAnswerCoverage(ActorPlan plan, ActorCoverageResponse response,
		ActorSnapshotService.SessionCoverage raw, CompiledActorQuery compiled, LocalDate historyFrom, String status) {

		/**
		 * @return whether the answer can be computed now
		 */
		public boolean ready() {
			return this.scan() != null;
		}

		/**
		 * @return the day bounds and pinned revision the answer reads; null when it cannot be computed yet
		 */
		public ActorScan scan() {
			return this.compiled == null ? null : this.compiled.scan();
		}

		/**
		 * Starts the response over the plan's window with the coverage; the caller adds the fields of its answer.
		 *
		 * @param startedAt when the work on the answer began, from {@link System#nanoTime}
		 * @return the builder
		 */
		QueryResponseBuilder respond(long startedAt) {
			ActorWindow window = this.plan.window();
			return QueryResponse.forWindow(UtcDays.startOfDay(window.firstDay()),
				UtcDays.startOfDay(window.lastDay().plusDays(1)), startedAt, this.response);
		}
	}
}
