package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.ActorSnapshotService;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.ActorPresenceCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.ActorPresencePlan;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.ActorPresenceRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPartition;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.ActorPresenceSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.CompiledActorPresence;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.PresenceMeasure;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindow;
import cc.fascinated.prism.analytics.query.compiler.shared.window.QueryWindows;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult.Acquisition;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult.Group;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult.Series;
import cc.fascinated.prism.analytics.query.dto.actor.QueryPresence;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import cc.fascinated.prism.analytics.query.service.execution.QueryRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
	private final ActorDayBackfillService actorDayBackfillService;
	private final PackRegistry packRegistry;
	private final QueryRunner queryRunner;
	private final QueryProperties queryProperties;
	private final IngestProperties ingestProperties;
	private final Clock clock;
	private final QueryWindows queryWindows;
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
	 * @param ingestProperties        the lateness allowance of the ingest
	 * @param clock                   the clock that dates the answer's freshness
	 * @param queryWindows            resolves the bucket window of a presence series
	 * @param serverScopeResolver     resolves a {@code server_scope} to its server
	 */
	public ActorPresenceService(ActorKindService actorKindService, ActorSnapshotService actorSnapshotService,
		ActorDayBackfillService actorDayBackfillService, PackRegistry packRegistry, QueryRunner queryRunner,
		QueryProperties queryProperties, IngestProperties ingestProperties, Clock clock, QueryWindows queryWindows,
		ServerScopeResolver serverScopeResolver) {
		this.actorKindService = actorKindService;
		this.actorSnapshotService = actorSnapshotService;
		this.actorDayBackfillService = actorDayBackfillService;
		this.packRegistry = packRegistry;
		this.queryRunner = queryRunner;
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

		ActorSnapshotService.ActorSnapshot snapshot = this.actorSnapshotService.snapshot(projectId, kindName, from, to);
		ActorPartition partition = ActorPartitions.select(this.serverScopeResolver, projectId, snapshot.rules(), request);
		ActorPresencePlan plan = ActorPresenceCompiler.plan(projectId, this.packRegistry.require(project.getType()),
			snapshot.rules(), new ActorPresenceRequest(measure, from, to, GROUP_BY_SERVER.equals(groupBy),
				partition == null ? null : partition.value(),
				membershipWindow(options.membership(), measure), options.limit(), request.acquisitionDimension(), buckets),
			project.getRetentionDays(), this.queryProperties);

		ActorSnapshotService.SessionCoverage raw = snapshot.coverage();
		if (raw.builtAt() == null || raw.receiptUntil() == null || raw.historyFrom() == null) {
			return respond(from, to, startedAt, unavailable(measure, CompiledActorPresence.BUILDING, raw, null, null));
		}
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC);
		boolean backfilled = !raw.fenced()
			&& this.actorDayBackfillService.isBackfilled(projectId, kindName, project.getRetentionDays(), today);
		Instant asOf = resolveAsOf(options.asOf(), raw);
		if (options.snapshotRevision() != null && options.snapshotRevision() != snapshot.publishedRevision()) {
			throw new ApiException(HttpStatus.CONFLICT, "presence_snapshot_moved",
				"The data changed since this answer. Reload the page to see the latest values.");
		}

		ActorCoverage coverage = new ActorCoverage(asOf,
			LocalDate.ofInstant(raw.historyFrom(), ZoneOffset.UTC), backfilled, this.ingestProperties.maxTimestampAge(),
			snapshot.publishedRevision(), snapshot.publishedRulesRevision());
		CompiledActorPresence compiled = ActorPresenceCompiler.compile(plan, coverage, asOf, this.queryProperties);
		if (!CompiledActorPresence.OK.equals(compiled.status())) {
			return respond(from, to, startedAt,
				unavailable(measure, compiled.status(), raw, asOf, snapshot.publishedRevision()));
		}

		Frame frame = frame(measure, from, asOf, raw, snapshot.publishedRevision());
		QuerySettings settings = ClickHouseQuerySettings.guardrails(this.queryProperties);
		PresenceResult result = switch (measure) {
			case RETAINED_REACH, FIRST_OBSERVED_COUNT -> reach(plan, compiled.scan(), settings, frame);
			case PRESENCE_SERIES -> series(plan, compiled.scan(), settings, frame);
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
	 * Answers the reach or the first-observation count. Network reach and first observations come from the membership
	 * rows; a partition's come from its session ranges.
	 */
	private PresenceResult reach(ActorPresencePlan plan, ActorScan scan, QuerySettings settings, Frame frame) {
		QueryRow row = this.queryRunner.run(ActorPresenceSql.reach(plan, scan, settings)).get(0);
		boolean retained = frame.measure() == PresenceMeasure.RETAINED_REACH;
		return frame.result(retained ? row.getLong("reach") : null, retained ? null : row.getLong("first_observed"),
			null, null, null, null, null);
	}

	/**
	 * Answers the presence series from one statement whose rows are bucket rows and, at bucket {@code -1}, one summary row
	 * per series. With {@code group_by server} the servers are ranked by their peak and only the first {@code maxGroups} are
	 * returned; the rest are counted, not summed. Limit each sweep to one thread so concurrent dashboard panels share
	 * execution capacity. The sweep reads one session table with fixed predicates, so skip the cost of estimating
	 * selectivity from column statistics on every refresh.
	 */
	private PresenceResult series(ActorPresencePlan plan, ActorScan scan, QuerySettings settings, Frame frame) {
		QueryResult<ClickHouseRow> rows = this.queryRunner.run(ActorPresenceSql.series(plan, scan,
			this.queryProperties.maxGroups(), settings.serverSetting("max_threads", "1").serverSetting("use_statistics", "0")));
		Map<String, Map<Long, QueryRow>> buckets = new HashMap<>();
		Map<String, QueryRow> summaryBySeries = new HashMap<>();
		BucketColumns bucketColumns = new BucketColumns(rows.column("ccu"), rows.column("pcu"), rows.column("peak_at"));
		int seriesColumn = rows.column("series");
		int bucketColumn = rows.column("bucket");
		for (QueryRow row : rows) {
			String name = row.getString(seriesColumn);
			long bucket = row.getLong(bucketColumn);
			if (bucket < 0) {
				summaryBySeries.put(name, row);
			} else {
				buckets.computeIfAbsent(name, (key) -> new HashMap<>()).put(bucket, row);
			}
		}

		Boolean truncated = null;
		Long totalGroups = null;
		List<String> names = List.of(plan.partitionValue() == null ? "" : plan.partitionValue());
		if (plan.byServer()) {
			names = summaryBySeries.entrySet().stream()
				.sorted(Comparator.comparingLong((entry) -> entry.getValue().getLong("series_rank")))
				.map(Map.Entry::getKey).toList();
			totalGroups = names.isEmpty() ? 0L : summaryBySeries.values().iterator().next().getLong("total_groups");
			truncated = totalGroups > names.size();
		}

		List<Long> timestamps = new ArrayList<>(plan.bucketCount());
		for (int bucket = 0; bucket < plan.bucketCount(); bucket++) {
			timestamps.add(plan.bucketFromMillis() + bucket * plan.bucketWidthMillis());
		}
		List<Series> series = new ArrayList<>(names.size());
		for (String name : names) {
			series.add(seriesOf(plan, frame, name, timestamps, buckets.getOrDefault(name, Map.of()), bucketColumns,
				summaryBySeries.get(name)));
		}
		return frame.result(null, null, timestamps, series, truncated, totalGroups, null);
	}

	/**
	 * Shapes one series. A bucket is covered when it starts after the retained history begins and ends by the as-of
	 * instant; an uncovered bucket is null. A covered bucket with no row is empty, so it reads zero.
	 *
	 * @param plan          the presence plan
	 * @param frame         the snapshot the answer reads
	 * @param name          the series name
	 * @param timestamps    the bucket starts
	 * @param rows          the series' bucket rows by bucket position
	 * @param bucketColumns the positions of the bucket rows' values
	 * @param summary       the series' summary row with its exact peak and current count, or {@code null}
	 * @return the series
	 */
	private static Series seriesOf(ActorPresencePlan plan, Frame frame, String name, List<Long> timestamps,
		Map<Long, QueryRow> rows, BucketColumns bucketColumns, QueryRow summary) {
		long historyFromMillis = frame.raw().historyFrom().toEpochMilli();
		long asOfMillis = frame.asOf().toEpochMilli();
		List<Long> ccu = new ArrayList<>(timestamps.size());
		List<Long> pcu = new ArrayList<>(timestamps.size());
		List<Long> peakAt = new ArrayList<>(timestamps.size());
		for (int bucket = 0; bucket < timestamps.size(); bucket++) {
			long start = timestamps.get(bucket);
			boolean covered = start >= historyFromMillis && start + plan.bucketWidthMillis() <= asOfMillis;
			QueryRow row = rows.get((long) bucket);
			if (!covered) {
				ccu.add(null);
				pcu.add(null);
				peakAt.add(null);
			} else if (row == null) {
				ccu.add(0L);
				pcu.add(0L);
				peakAt.add(null);
			} else {
				ccu.add(row.getLong(bucketColumns.ccu()));
				pcu.add(row.getLong(bucketColumns.pcu()));
				peakAt.add(row.getLong(bucketColumns.pcu()) == 0 ? null : row.getLong(bucketColumns.peakAt()));
			}
		}
		long peak = summary == null ? 0L : summary.getLong("peak");
		Long peakTime = peak == 0 || summary == null ? null : summary.getLong("peak_time");
		Map<String, String> group = plan.byServer() ? Map.of("server", name) : null;
		return new Series(group, summary == null ? 0L : summary.getLong("current_count"), ccu, pcu, peakAt, peak, peakTime);
	}

	/**
	 * Answers the acquisition breakdown: the scoped actors grouped by their first-touch value. Actors with an entry whose
	 * first-touch state has not arrived are counted apart, and the groups listed are the largest ones.
	 */
	private PresenceResult acquisition(ActorPresencePlan plan, ActorScan scan, QuerySettings settings, Frame frame) {
		QueryResult<ClickHouseRow> rows = this.queryRunner.run(ActorPresenceSql.acquisition(plan, scan, settings));
		long total = 0;
		long incomplete = 0;
		List<Group> groups = new ArrayList<>();
		long listed = 0;
		if (!rows.isEmpty()) {
			total = rows.getFirst().getLong("total");
			incomplete = rows.getFirst().getLong("incomplete");
		}
		for (ClickHouseRow row : rows) {
			String kind = row.getString("kind");
			if (INCOMPLETE_KIND.equals(kind) || groups.size() == plan.limit()) {
				continue;
			}
			long count = row.getLong("n");
			groups.add(new Group(VALUE_KIND.equals(kind) ? row.getString("label") : null, count));
			listed += count;
		}
		Acquisition acquisition = new Acquisition(total, incomplete, groups, total - incomplete - listed);
		return frame.result(null, null, null, null, null, null, acquisition);
	}

	/**
	 * Builds the answer of an unavailable query: its status and the snapshot it would have read, and no measure.
	 */
	private static PresenceResult unavailable(PresenceMeasure measure, String status,
		ActorSnapshotService.SessionCoverage raw, Instant asOf, Long snapshotRevision) {
		return new PresenceResult(measure.wireName(), status, null, asOf, raw.builtAt(), raw.historyFrom(),
			raw.receiptUntil(), snapshotRevision, null, null, null, null, null, null, null, null);
	}

	private record BucketColumns(int ccu, int pcu, int peakAt) {
	}

	private static QueryResponse respond(Instant from, Instant to, long startedAt, PresenceResult result) {
		return QueryResponse.ofPresence(from, to, (System.nanoTime() - startedAt) / 1_000_000L, result);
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
