package cc.fascinated.prism.analytics.query.compiler.actor.presence;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.common.time.UtcDays;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Validates a presence request against its kind and binds it to one snapshot. Presence reads the same snapshot as the
 * other actor queries: the kind's watermark, retained history and published revision.
 */
public final class ActorPresenceCompiler {

	/** Default number of acquisition groups listed before the remainder. */
	public static final int DEFAULT_LIMIT = 10;

	/** How far a presence answer may lag behind now before it is flagged stale. */
	public static final Duration STALE_AFTER = Duration.ofSeconds(150);

	/**
	 * Checks the request against the kind's rules and the limits, and builds the immutable plan.
	 *
	 * @param projectId  the authorized project
	 * @param pack       the project's type pack, which declares the first-activity events
	 * @param rules      the kind's published rules
	 * @param request    the parsed presence options
	 * @param retentionDays the project's retention in days
	 * @param properties the query limits
	 * @return the plan
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the request breaks a rule or
	 *                                                        a limit
	 */
	public static ActorPresencePlan plan(UUID projectId, ProjectPack pack, ActorRules rules, ActorPresenceRequest request,
		int retentionDays, QueryProperties properties) {
		if (!request.from().isBefore(request.to())) {
			throw QueryErrors.invalid("from must be before to");
		}
		if (capsTimeRange(request)
			&& Duration.between(request.from(), request.to()).compareTo(properties.maxTimeRange()) > 0) {
			throw QueryErrors.invalid("The time range can be at most " + properties.maxTimeRange().toDays() + " days");
		}
		if (request.byServer()) {
			if (request.measure() != PresenceMeasure.PRESENCE_SERIES) {
				throw QueryErrors.invalid("group_by applies to presence_series only");
			}
			if (request.partitionValue() != null) {
				throw QueryErrors.invalid("group_by server cannot be combined with a server filter");
			}
		}
		if ((request.partitionValue() != null || request.byServer()) && rules.partition() == null) {
			throw QueryErrors.invalid("this actor kind has no partition");
		}
		String dimension = request.acquisitionDimension();
		if (request.measure() == PresenceMeasure.ACQUISITION_BREAKDOWN) {
			if (!rules.declaresAcquisition(dimension)) {
				throw QueryErrors.invalid("acquisition_dimension must name a declared acquisition dimension of this actor kind");
			}
		} else if (dimension != null) {
			throw QueryErrors.invalid("acquisition_dimension applies to acquisition_breakdown only");
		}
		int limit = request.limit() == null ? DEFAULT_LIMIT : request.limit();
		if (limit < 1 || limit > properties.maxGroups()) {
			throw QueryErrors.invalid("limit must be from 1 to " + properties.maxGroups());
		}
		if (request.measure() == PresenceMeasure.PRESENCE_SERIES && request.buckets() == null) {
			throw new IllegalStateException("presence_series needs a bucket window");
		}
		long bucketWidth = request.measure() == PresenceMeasure.PRESENCE_SERIES ? request.buckets().interval().seconds() * 1000L : 0L;
		long bucketFrom = request.measure() == PresenceMeasure.PRESENCE_SERIES ? request.buckets().fromMillis() : request.from().toEpochMilli();
		int bucketCount = request.measure() == PresenceMeasure.PRESENCE_SERIES
			? (int) ((request.buckets().toMillis() - bucketFrom) / bucketWidth) : 0;
		List<String> qualifyingNames = rules.streams() == null || rules.streams().isEmpty()
			? (rules.activity() == null ? List.of() : List.copyOf(rules.activity()))
			: rules.streams().stream().flatMap((stream) -> Stream.of(stream.join(), stream.heartbeat()))
				.distinct().toList();
		List<String> firstActivityNames = pack.firstActivityNames();
		return new ActorPresencePlan(projectId, rules.kind(), request.measure(), qualifyingNames, firstActivityNames,
			rules.partition(), request.partitionValue(), request.byServer(), request.from(), request.to(), bucketFrom,
			bucketWidth, bucketCount, dimension, request.windowMembership(), limit, retentionDays);
	}

	/**
	 * Decides whether the request's range must fit the time range cap. Retained reach and retained acquisition read the
	 * whole retained history rather than the requested range, so the range only bounds the answer's window for the
	 * other measures and for acquisition limited to the window.
	 *
	 * @param request the parsed presence options
	 * @return {@code true} when the range is capped
	 */
	private static boolean capsTimeRange(ActorPresenceRequest request) {
		if (request.measure() == PresenceMeasure.RETAINED_REACH) {
			return false;
		}
		return request.measure() != PresenceMeasure.ACQUISITION_BREAKDOWN || request.windowMembership();
	}

	/**
	 * Binds a plan to the snapshot. The retained scan starts at the retention floor, or at the first history day when the
	 * retention has cut into history, and runs through the as-of day. Days after the watermark's settled day are read raw.
	 *
	 * @param plan       the validated plan
	 * @param coverage   the snapshot's watermark, history start, backfill state and pinned revisions
	 * @param asOf       the instant the answer is current at: the watermark, or an earlier covered instant
	 * @param properties the query limits
	 * @return the status and the scan; no statement is built when the status is not {@code ok}
	 */
	public static CompiledActorPresence compile(ActorPresencePlan plan, ActorCoverage coverage, Instant asOf,
		QueryProperties properties) {
		if (!coverage.backfilled()) {
			return new CompiledActorPresence(CompiledActorPresence.BUILDING, null);
		}
		LocalDate asOfDay = LocalDate.ofInstant(asOf, ZoneOffset.UTC);
		LocalDate historyFrom = coverage.historyFromDay();
		LocalDate scanFrom = ActorQueryCompiler.scanFrom(asOfDay, plan.retentionDays(), historyFrom);
		LocalDate relationEnd = asOfDay.plusDays(1);
		long scanDays = ChronoUnit.DAYS.between(scanFrom, relationEnd);
		LocalDate completeEnd = plan.partitionValue() == null && !plan.byServer()
			? UtcDays.max(scanFrom, UtcDays.min(coverage.provisionalFrom(), relationEnd))
			: scanFrom;
		ActorScan scan = new ActorScan(scanFrom, relationEnd, completeEnd, LocalDate.ofInstant(plan.from(), ZoneOffset.UTC),
			LocalDate.ofInstant(plan.to(), ZoneOffset.UTC), asOf, coverage.publishedRevision(),
			coverage.publishedRulesRevision());
		if (scanDays > properties.retainedScanBudget().toDays()) {
			return new CompiledActorPresence(CompiledActorPresence.OVER_BUDGET, scan);
		}
		return new CompiledActorPresence(CompiledActorPresence.OK, scan);
	}
}
