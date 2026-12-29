package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPartition;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.ActorPresenceCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.ActorPresencePlan;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.ActorPresenceRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.ActorPresenceSql;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.CompiledActorPresence;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.PresenceMeasure;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.PresenceWindow;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindow;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindows;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult.Acquisition;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult.Group;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult.Series;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult;
import cc.fascinated.prism.analytics.query.dto.actor.QueryPresence;
import cc.fascinated.prism.analytics.query.service.actor.ActorCountReader.Origins;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import cc.fascinated.prism.analytics.query.service.execution.QueryRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Answers the presence measures of an actor kind: reach, first observations, the presence series and acquisition
 * breakdowns. Every answer reads one pinned snapshot, and a value the snapshot cannot give yet is null, never zero.
 */
@Service
public class ActorPresenceService {

	/** The {@code group_by} value that returns one presence series per server. */
	private static final String GROUP_BY_SERVER = "server";

	/** The {@code membership} value that limits an acquisition breakdown to actors active in the range. */
	private static final String MEMBERSHIP_WINDOW = "window";

	/** The {@code membership} value that counts every retained actor of the scope. */
	private static final String MEMBERSHIP_RETAINED = "retained";

	/** The statement kind of an acquisition group that has a first-touch value. */
	private static final String VALUE_KIND = "value";

	/** The statement kind of an acquisition entry whose first-touch state has not arrived. */
	private static final String INCOMPLETE_KIND = "incomplete";

	private final ActorKindService actorKindService;
	private final ActorSnapshotService actorSnapshotService;
	private final QueryRunner queryRunner;
	private final PresenceReader presenceReader;
	private final ActorCountReader countReader;
	private final QueryProperties queryProperties;
	private final IngestProperties ingestProperties;
	private final Clock clock;
	private final QueryWindows queryWindows;
	private final ServerScopeResolver serverScopeResolver;

	/**
	 * Creates the service.
	 *
	 * @param actorKindService     reads the enabled kinds and their rules
	 * @param actorSnapshotService pins the kind's snapshot for one query
	 * @param queryRunner          runs the compiled statements
	 * @param presenceReader       reads how many actors were connected when
	 * @param countReader          reads what is counted over all actors
	 * @param queryProperties      the query limits
	 * @param ingestProperties     the lateness allowance of the ingest
	 * @param clock                the clock that dates the answer's freshness
	 * @param queryWindows         resolves the bucket window of a presence series
	 * @param serverScopeResolver  resolves a {@code server_scope} to its server
	 */
	public ActorPresenceService(ActorKindService actorKindService, ActorSnapshotService actorSnapshotService,
		QueryRunner queryRunner, PresenceReader presenceReader, ActorCountReader countReader,
		QueryProperties queryProperties, IngestProperties ingestProperties, Clock clock, QueryWindows queryWindows,
		ServerScopeResolver serverScopeResolver) {
		this.actorKindService = actorKindService;
		this.actorSnapshotService = actorSnapshotService;
		this.queryRunner = queryRunner;
		this.presenceReader = presenceReader;
		this.countReader = countReader;
		this.queryProperties = queryProperties;
		this.ingestProperties = ingestProperties;
		this.clock = clock;
		this.queryWindows = queryWindows;
		this.serverScopeResolver = serverScopeResolver;
	}

	/**
	 * Runs a presence query for a project the caller may view. The request's {@code presence} block selects the measure.
	 *
	 * @param projectId the authorised project, from the access check; the only scope the query reads
	 * @param project   the project row, which gives its type and retention
	 * @param request   the query; {@code actor_kind} names the kind and {@code presence} is set
	 * @return the answer, with its status, quality and the snapshot it read
	 * @throws ApiException 400 {@code invalid_query} for a request the kind or the limits cannot answer, 400
	 *                      {@code unknown_actor_kind} when the project does not enable the kind, 409
	 *                      {@code presence_snapshot_moved} when the data changed since {@code snapshot_revision}, 503
	 *                      {@code query_unavailable} when ClickHouse cannot answer
	 */
	public QueryResponse query(UUID projectId, ProjectView project, QueryRequest request) {
		long startedAt = System.nanoTime();
		String kindName = ActorQueryService.requireActorKind(request);
		ActorQueryService.rejectUnsupportedFields(request);
		rejectFieldsOutsidePresence(request);
		actorKindService.require(projectId, kindName);
		QueryPresence options = request.presence();
		PresenceMeasure measure = WireNamed.parse(PresenceMeasure.class, options.measure(), "measure");
		Instant from = QueryWindows.parseInstant(request.from(), "from");
		Instant to = QueryWindows.parseInstant(request.to(), "to");
		if (request.interval() != null && measure != PresenceMeasure.PRESENCE_SERIES) {
			throw QueryErrors.invalid("interval applies to presence_series only");
		}
		QueryWindow buckets = measure == PresenceMeasure.PRESENCE_SERIES ? this.queryWindows.resolve(request, false) : null;
		String groupBy = options.groupBy();
		if (groupBy != null && !GROUP_BY_SERVER.equals(groupBy)) {
			throw QueryErrors.invalid("group_by must be server");
		}

		ActorSnapshotService.ActorSnapshot snapshot = this.actorSnapshotService.snapshot(projectId, kindName);
		ActorPartition partition = ActorPartitions.select(this.serverScopeResolver, projectId, snapshot.rules(), request);
		ActorPresencePlan plan = ActorPresenceCompiler.plan(projectId, snapshot.rules(),
			new ActorPresenceRequest(measure, from, to, GROUP_BY_SERVER.equals(groupBy),
				partition == null ? null : partition.value(),
				membershipWindow(options.membership(), measure), options.limit(), request.acquisitionDimension(), buckets),
			project.getRetentionDays(), this.queryProperties);

		ActorSnapshotService.SessionCoverage raw = snapshot.coverage();
		if (!raw.isBuilt()) {
			return respond(from, to, startedAt, unavailable(measure, CompiledActorPresence.BUILDING, raw, null, null));
		}
		Instant asOf = resolveAsOf(options.asOf(), raw);
		ActorPins pins = pin(snapshot.pins(), options.snapshotRevision());

		ActorCoverage coverage = new ActorCoverage(asOf,
			LocalDate.ofInstant(raw.historyFrom(), ZoneOffset.UTC), raw.fenced(), this.ingestProperties.maxTimestampAge(),
			pins);
		CompiledActorPresence compiled = ActorPresenceCompiler.compile(plan, coverage, asOf, this.queryProperties);
		if (!CompiledActorPresence.OK.equals(compiled.status())) {
			return respond(from, to, startedAt,
				unavailable(measure, compiled.status(), raw, asOf, pins.revision()));
		}

		Frame frame = frame(measure, from, asOf, raw, pins.revision());
		QuerySettings settings = ActorSql.settings(this.queryProperties);
		PresenceResult result = switch (measure) {
			case RETAINED_REACH -> reach(plan, compiled.scan(), settings, frame);
			case FIRST_OBSERVED_COUNT -> firstObserved(plan, compiled.scan(), frame);
			case PRESENCE_SERIES -> series(plan, compiled.scan(), frame);
			case ACQUISITION_BREAKDOWN -> acquisition(plan, compiled.scan(), settings, frame);
		};
		return respond(from, to, startedAt, result);
	}

	/**
	 * Rejects the fields of the other sources and of the measures that presence never takes.
	 *
	 * @throws ApiException 400 {@code invalid_query} naming the first field presence does not accept
	 */
	private static void rejectFieldsOutsidePresence(QueryRequest request) {
		Map<String, Boolean> unsupported = new LinkedHashMap<>();
		unsupported.put("metric", request.metric() != null);
		unsupported.put("metrics", request.metrics() != null && !request.metrics().isEmpty());
		unsupported.put("aggregation", request.aggregation() != null);
		unsupported.put("stream", request.stream() != null);
		unsupported.put("horizon_days", request.horizonDays() != null && !request.horizonDays().isEmpty());
		unsupported.put("acquisition_value", request.acquisitionValue() != null);
		ActorRequestFields.rejectUnsupported(unsupported, "presence");
	}

	/**
	 * @return whether an acquisition breakdown counts only actors active in the range
	 * @throws ApiException 400 {@code invalid_query} for an unknown membership, or one given to another measure
	 */
	private static boolean membershipWindow(String membership, PresenceMeasure measure) {
		if (membership == null || MEMBERSHIP_RETAINED.equals(membership)) {
			return false;
		}
		if (!MEMBERSHIP_WINDOW.equals(membership)) {
			throw QueryErrors.invalid("membership must be retained or window");
		}
		if (measure != PresenceMeasure.ACQUISITION_BREAKDOWN) {
			throw QueryErrors.invalid("membership applies to acquisition_breakdown only");
		}
		return true;
	}

	/**
	 * Pins the snapshot an earlier answer read, so a page asks all of its questions about the same data, or the newest one.
	 *
	 * @throws ApiException 409 {@code presence_snapshot_moved} when that snapshot can no longer be read
	 */
	private static ActorPins pin(ActorPins newest, Long snapshotRevision) {
		if (snapshotRevision == null) {
			return newest;
		}
		if (!newest.holds(snapshotRevision)) {
			throw new ApiException(HttpStatus.CONFLICT, "presence_snapshot_moved",
				"The data changed since this answer. Reload the page to see the latest values.");
		}
		return newest.at(snapshotRevision);
	}

	/**
	 * Resolves the instant the answer is current at: the requested {@code as_of}, which must be a covered instant, or the
	 * latest covered instant when none is given.
	 *
	 * @throws ApiException 400 {@code invalid_query} when {@code as_of} falls outside the covered history
	 */
	private static Instant resolveAsOf(String asOfText, ActorSnapshotService.SessionCoverage raw) {
		if (asOfText == null) {
			return raw.receiptUntil();
		}
		Instant asOf = QueryWindows.parseInstant(asOfText, "as_of");
		if (asOf.isBefore(raw.historyFrom()) || asOf.isAfter(raw.receiptUntil())) {
			throw QueryErrors.invalid("as_of must be within the covered history, up to the latest covered instant");
		}
		return asOf;
	}

	/**
	 * Builds the fields every answer shares, and works out whether the answer is stale or only partly covered.
	 */
	private Frame frame(PresenceMeasure measure, Instant from, Instant asOf, ActorSnapshotService.SessionCoverage raw,
		long snapshotRevision) {
		boolean stale = Duration.between(asOf, this.clock.instant()).compareTo(ActorPresenceCompiler.STALE_AFTER) > 0;
		String quality;
		if (stale) {
			quality = "stale";
		} else if (from.isBefore(raw.historyFrom())) {
			quality = "partial";
		} else {
			quality = "fresh";
		}
		return new Frame(measure, asOf, raw, snapshotRevision, quality, stale);
	}

	/**
	 * Answers how many actors were seen in the range; for a partition, how many were connected to it.
	 */
	private PresenceResult reach(ActorPresencePlan plan, ActorScan scan, QuerySettings settings, Frame frame) {
		QueryRow row = this.queryRunner.run(ActorPresenceSql.reach(plan, scan, settings)).get(0);
		return frame.result(row.getLong("reach"), null, null, null, null, null, null);
	}

	/**
	 * Answers how many actors were seen for the first time in the range.
	 */
	private PresenceResult firstObserved(ActorPresencePlan plan, ActorScan scan, Frame frame) {
		long until = Math.min(plan.to().toEpochMilli(), scan.receiptUntil().toEpochMilli());
		return frame.result(null, countReader.firstObserved(scan, plan.partitionValue(), plan.from().toEpochMilli(), until), null,
			null, null, null, null);
	}

	/**
	 * Answers the presence series. With {@code group_by server} the servers are ranked by their highest level over the
	 * retained history and only the first {@code maxGroups} are returned; the rest are counted, not summed.
	 */
	private PresenceResult series(ActorPresencePlan plan, ActorScan scan, Frame frame) {
		long horizon = scan.receiptUntil().toEpochMilli();
		PresenceWindow window = new PresenceWindow(plan.from().toEpochMilli(), Math.min(plan.to().toEpochMilli(), horizon),
			horizon, plan.bucketFromMillis(), plan.bucketWidthMillis(), plan.bucketCount());
		List<Long> timestamps = new ArrayList<>(plan.bucketCount());
		for (int bucket = 0; bucket < plan.bucketCount(); bucket++) {
			timestamps.add(plan.bucketFromMillis() + bucket * plan.bucketWidthMillis());
		}
		if (!plan.byServer()) {
			PresenceTimeline timeline = presenceReader.timeline(scan, plan.partitionValue(), window);
			return frame.result(null, null, timestamps, List.of(seriesOf(plan, scan, frame, null, timestamps, timeline)), null, null,
				null);
		}
		PresenceReader.Ranked ranked = presenceReader.ranked(scan, window, queryProperties.maxGroups());
		List<Series> series = new ArrayList<>(ranked.timelines().size());
		ranked.timelines().forEach((server, timeline) ->
			series.add(seriesOf(plan, scan, frame, Map.of("server", server), timestamps, timeline)));
		return frame.result(null, null, timestamps, series, ranked.total() > series.size(), ranked.total(), null);
	}

	/**
	 * Shapes one series. A bucket is covered when it starts after the retained history begins and ends by the as-of
	 * instant; an uncovered bucket is null. A covered bucket nobody was connected in reads zero.
	 */
	private static Series seriesOf(ActorPresencePlan plan, ActorScan scan, Frame frame, Map<String, String> group,
		List<Long> timestamps, PresenceTimeline timeline) {
		long historyFromMillis = Math.max(frame.raw().historyFrom().toEpochMilli(), UtcDays.startMillis(scan.scanFrom()));
		long asOfMillis = frame.asOf().toEpochMilli();
		PresenceTimeline.Buckets buckets = timeline.buckets();
		List<Long> ccu = new ArrayList<>(timestamps.size());
		List<Long> pcu = new ArrayList<>(timestamps.size());
		List<Long> peakAt = new ArrayList<>(timestamps.size());
		for (int bucket = 0; bucket < timestamps.size(); bucket++) {
			long start = timestamps.get(bucket);
			boolean covered = start >= historyFromMillis && start + plan.bucketWidthMillis() <= asOfMillis;
			long peak = buckets.peaks()[bucket];
			ccu.add(covered ? buckets.levels()[bucket] : null);
			pcu.add(covered ? peak : null);
			peakAt.add(covered && peak > 0 ? buckets.peakAts()[bucket] : null);
		}
		PresenceTimeline.Summary summary = timeline.summary();
		return new Series(group, summary.current(), ccu, pcu, peakAt, summary.peak(),
			summary.peak() == 0 ? null : summary.peakAt());
	}

	/**
	 * Answers the acquisition breakdown: the scoped actors grouped by their first-touch value. Actors with an entry whose
	 * first-touch state has not arrived are counted apart, and the groups listed are the largest ones.
	 */
	private PresenceResult acquisition(ActorPresencePlan plan, ActorScan scan, QuerySettings settings, Frame frame) {
		Origins origins = (plan.windowMembership() ? Optional.<Origins>empty()
			: countReader.origins(scan, plan.partitionValue(), plan.acquisitionDimension()))
			.orElseGet(() -> readOrigins(ActorPresenceSql.acquisition(plan, scan, settings)));
		List<Group> groups = List.copyOf(origins.groups().subList(0, Math.min(plan.limit(), origins.groups().size())));
		long listed = groups.stream().mapToLong(Group::count).sum();
		return frame.result(null, null, null, null, null, null, new Acquisition(origins.total(), origins.incomplete(), groups,
			origins.total() - origins.incomplete() - listed));
	}

	private Origins readOrigins(ActorStatement statement) {
		QueryResult<ClickHouseRow> rows = this.queryRunner.run(statement);
		if (rows.isEmpty()) {
			return new Origins(0, 0, List.of());
		}
		List<Group> groups = new ArrayList<>(rows.size());
		for (ClickHouseRow row : rows) {
			String kind = row.getString("kind");
			if (!INCOMPLETE_KIND.equals(kind)) {
				groups.add(new Group(VALUE_KIND.equals(kind) ? row.getString("label") : null, row.getLong("n")));
			}
		}
		return new Origins(rows.getFirst().getLong("total"), rows.getFirst().getLong("incomplete"), groups);
	}

	/**
	 * Builds the answer of an unavailable query: its status and the snapshot it would have read, and no measure.
	 */
	private static PresenceResult unavailable(PresenceMeasure measure, String status,
		ActorSnapshotService.SessionCoverage raw, Instant asOf, Long snapshotRevision) {
		return new PresenceResult(measure.wireName(), status, null, asOf, raw.builtAt(), raw.historyFrom(),
			raw.receiptUntil(), snapshotRevision, null, null, null, null, null, null, null, null);
	}

	private static QueryResponse respond(Instant from, Instant to, long startedAt, PresenceResult result) {
		return QueryResponse.forWindow(from, to, startedAt, null).presence(result).build();
	}

	/**
	 * The fields every answer shares.
	 *
	 * @param measure         the measure answered
	 * @param asOf            the instant the answer is current at
	 * @param raw             the snapshot's coverage, which gives the history start and the watermark
	 * @param snapshotRevision the revision the answer read
	 * @param quality         {@code fresh}, {@code stale} or {@code partial}
	 * @param stale           whether the answer is more than the stale threshold behind now
	 */
	private record Frame(PresenceMeasure measure, Instant asOf, ActorSnapshotService.SessionCoverage raw,
		long snapshotRevision, String quality, boolean stale) {

		/**
		 * Builds the answer with this frame's shared fields.
		 */
		PresenceResult result(Long retainedReach, Long firstObservedCount, List<Long> timestamps, List<Series> series,
			Boolean truncated, Long totalGroups, Acquisition acquisition) {
			return new PresenceResult(this.measure.wireName(), CompiledActorPresence.OK, this.quality, this.asOf,
				this.raw.builtAt(), this.raw.historyFrom(), this.raw.receiptUntil(), this.snapshotRevision,
				this.stale, retainedReach, firstObservedCount, timestamps, series, truncated, totalGroups, acquisition);
		}
	}
}
