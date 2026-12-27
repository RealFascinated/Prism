package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionValue;
import cc.fascinated.prism.analytics.query.compiler.actor.daily.ActorDailySql;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.ActorCohortSql;
import cc.fascinated.prism.analytics.query.compiler.actor.segment.SegmentCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.session.ActorSessionSql;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.common.time.UtcDays;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Compiles an actor query in two steps. {@link #plan} checks the request's shape with no I/O: metrics, window, horizons,
 * stream and partition, all taken from the project-type pack and the kind's rules. {@link #compile} then binds the plan
 * to one pinned snapshot, bounding the lookback and suppressing days after the watermark.
 * <p>
 * The compiler names no game event: qualifying names come from the kind's stream and activity, and first activity from
 * the pack.
 */
public final class ActorQueryCompiler {

	/** Longest event name a request may count, in characters. */
	public static final int MAX_EVENT_NAME_LENGTH = 128;

	/** Longest cohort horizon accepted, in days. */
	public static final int MAX_HORIZON_DAYS = 365;

	/** Property keys are interpolated into SQL, so they are limited to plain identifiers. */
	private static final Pattern KEY_PATTERN = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");

	/**
	 * Checks a request against its kind and the project's limits, and builds the immutable plan.
	 *
	 * @param projectId      the authorized project, from the session
	 * @param pack           the project's type pack, which declares the first-activity events
	 * @param rules          the kind's published rules
	 * @param request        the caller's query
	 * @param retentionDays  the project's retention in days
	 * @param properties     the query limits
	 * @return the plan
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the request breaks a limit
	 *                                                        or names something the kind or pack does not declare
	 */
	public static ActorPlan plan(UUID projectId, ProjectPack pack, ActorRules rules, ActorRequest request,
		int retentionDays, QueryProperties properties) {
		return plan(projectId, pack, rules, request, retentionDays, properties, qualifyingNames(rules, request.streamId()));
	}

	/**
	 * Plans a retention matrix. An actor counts as active on the kind's declared activity events whichever stream
	 * reported them, because a matrix never splits by stream. {@link #plan} instead requires the kind's stream join and
	 * heartbeat events to be activity, which a retention matrix does not need.
	 *
	 * @param projectId      the authorized project, from the session
	 * @param pack           the project's type pack, which declares the first-activity events
	 * @param rules          the kind's published rules
	 * @param request        the matrix query, which names no stream
	 * @param retentionDays  the project's retention in days
	 * @param properties     the query limits
	 * @return the plan
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the request breaks a limit
	 */
	public static ActorPlan planActivity(UUID projectId, ProjectPack pack, ActorRules rules, ActorRequest request,
		int retentionDays, QueryProperties properties) {
		return plan(projectId, pack, rules, request, retentionDays, properties, activityNames(rules));
	}

	private static ActorPlan plan(UUID projectId, ProjectPack pack, ActorRules rules, ActorRequest request,
		int retentionDays, QueryProperties properties, List<String> qualifyingNames) {
		List<ActorMetric> metrics = request.metrics();
		if (metrics == null || metrics.isEmpty()) {
			throw QueryErrors.invalid("metrics must name at least one metric");
		}
		ActorFamily family = metrics.getFirst().family();
		if (metrics.stream().anyMatch((metric) -> metric.family() != family)) {
			throw QueryErrors.invalid("metrics must all belong to one query shape");
		}
		ActorWindow window = request.window();
		if (window == null || window.firstDay().isAfter(window.lastDay())) {
			throw QueryErrors.invalid("the window must start on or before its last day");
		}
		long maxWindowDays = properties.maxTimeRange().toDays();
		if (window.dayCount() > maxWindowDays) {
			throw QueryErrors.invalid("the window may span at most " + maxWindowDays + " days");
		}
		List<Integer> horizonDays = horizons(family, request.horizonDays(), window, properties.maxCohortProbes());
		List<String> firstActivityNames = pack.firstActivityNames();
		if ((metrics.contains(ActorMetric.NEW_ENTRIES) || metrics.contains(ActorMetric.RETURNING_ENTRIES))
			&& firstActivityNames.isEmpty()) {
			throw QueryErrors.invalid("this project type declares no first-activity event, so entries cannot be counted");
		}
		String partitionValue = request.partition() == null ? null : request.partition().value();
		List<String> partitionNames = request.partition() == null ? List.of() : List.copyOf(request.partition().alternateNames());
		String partitionKey = partitionKey(rules, partitionValue);
		String acquisitionDimension = acquisitionDimension(rules, family, request.acquisitionDimension());
		ActorAcquisitionValue acquisitionValue = acquisitionValue(acquisitionDimension, request.acquisitionValue());
		List<String> activityStreamIds = activityStreamIds(rules);
		return new ActorPlan(projectId, rules.kind(), List.copyOf(metrics), qualifyingNames, firstActivityNames,
			partitionKey, partitionValue, partitionNames, window, horizonDays, retentionDays, acquisitionDimension,
			acquisitionValue, activityStreamIds, request.streamId(), rules.mode(), null, null);
	}

	/**
	 * Plans the activity of one actor: its sessions at actor scope over the window, with no stream, partition or metric
	 * choice. The caller pins the window to the retained history of the actor and the as-of day.
	 *
	 * @param projectId     the authorized project, from the session
	 * @param rules         the kind's published rules
	 * @param actorId       the actor, compared exactly
	 * @param window        the UTC days the sessions may start on
	 * @param retentionDays the project's retention in days
	 * @return the plan, whose family is {@link ActorFamily#SESSION}
	 */
	public static ActorPlan planProfileActivity(UUID projectId, ActorRules rules, String actorId, ActorWindow window,
		int retentionDays) {
		return new ActorPlan(projectId, rules.kind(), List.of(ActorMetric.SESSIONS), List.of(), List.of(), null, null,
			List.of(), window, List.of(), retentionDays, null, null, activityStreamIds(rules), null, rules.mode(), actorId, null);
	}

	/**
	 * Limits a daily, cohort or observed plan to the actors a segment predicate matches. Other shapes read sessions and
	 * lifecycle that the predicate does not cover, so they refuse it rather than ignore it.
	 *
	 * @param plan      the validated plan
	 * @param condition the predicate compiled by {@link SegmentCompiler#condition}
	 * @return the plan with the segment applied
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} for a session or lifecycle plan
	 */
	public static ActorPlan withSegment(ActorPlan plan, String condition) {
		if (plan.family() != ActorFamily.DAILY && plan.family() != ActorFamily.COHORT
			&& plan.family() != ActorFamily.OBSERVED) {
			throw QueryErrors.invalid("segment applies to daily, cohort and observed actor metrics only");
		}
		return new ActorPlan(plan.projectId(), plan.kind(), plan.metrics(), plan.qualifyingNames(),
			plan.firstActivityNames(), plan.partitionKey(), plan.partitionValue(), plan.partitionNames(), plan.window(),
			plan.horizonDays(), plan.retentionDays(), plan.acquisitionDimension(), plan.acquisitionValue(),
			plan.activityStreamIds(), plan.streamId(), plan.sessionMode(), plan.actorId(), condition);
	}

	/**
	 * Binds a plan to one snapshot and builds its statements. Nothing is read here; the caller runs the statements.
	 * <p>
	 * A kind whose history is still backfilling yields {@code building} and no statements, so no partial count is ever
	 * read as an answer. Days after the watermark's day are suppressed. A lookback reaching further than
	 * {@link QueryProperties#maxRetainedLookback()} is rejected before any scan.
	 *
	 * @param plan       the validated plan
	 * @param coverage   the snapshot's receipt watermark, first history day and backfill state
	 * @param properties the query limits
	 * @return the statements, or {@code building} when the kind's history is not complete
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the window needs more history
	 *                                                        than the query may scan
	 */
	public static CompiledActorQuery compile(ActorPlan plan, ActorCoverage coverage, QueryProperties properties) {
		if (!coverage.backfilled()) {
			return new CompiledActorQuery(List.of(), true, null, coverage);
		}
		// Session and lifecycle reads pin one published revision, so they never see a half-written publication.
		LocalDate receiptDay = LocalDate.ofInstant(coverage.receiptUntil(), ZoneOffset.UTC);
		LocalDate lastDay = UtcDays.min(plan.window().lastDay(), receiptDay);
		if (plan.window().firstDay().isAfter(lastDay)) {
			return new CompiledActorQuery(List.of(), false, null, coverage);
		}
		LocalDate historyFrom = coverage.historyFromDay();
		// A floor on or after the first history day cuts through that history, so the floor day is partial and is
		// dropped: retained history starts the day after it.
		LocalDate scanFrom = scanFrom(receiptDay, plan.retentionDays(), historyFrom);
		long lookbackDays = ChronoUnit.DAYS.between(scanFrom, plan.window().firstDay());
		if (lookbackDays > properties.maxRetainedLookback().toDays()) {
			throw QueryErrors.invalid("the window reaches back further than the query may scan");
		}
		// Daily and observed reads stop at the window's end, so last_seen cannot read past it.
		boolean endsWithWindow = plan.family() == ActorFamily.DAILY || plan.family() == ActorFamily.OBSERVED;
		LocalDate relationEnd = endsWithWindow ? lastDay.plusDays(1) : receiptDay.plusDays(1);
		LocalDate completeEnd = plan.partitionValue() == null
			? UtcDays.max(scanFrom, UtcDays.min(coverage.provisionalFrom(), relationEnd))
			: scanFrom;
		ActorScan scan = new ActorScan(scanFrom, relationEnd, completeEnd, plan.window().firstDay(), lastDay,
			coverage.receiptUntil(), coverage.publishedRevision(), coverage.publishedRulesRevision());
		QuerySettings settings = ClickHouseQuerySettings.guardrails(properties);
		List<ActorStatement> statements = switch (plan.family()) {
			case DAILY -> ActorDailySql.statements(plan, scan, settings);
			case OBSERVED -> List.of(ActorDailySql.observed(plan, scan, settings));
			case COHORT -> List.of(ActorCohortSql.statement(plan, scan,
				plan.acquisitionValue() == null ? null : ActorAcquisitionSql.selectorRelation(plan), settings));
			case SESSION -> List.of(ActorSessionSql.totals(plan, scan, settings));
			case LIFECYCLE -> List.of(ActorSessionSql.lifecycle(plan, scan, settings));
		};
		return new CompiledActorQuery(statements, false, scan, coverage);
	}

	/**
	 * Validates the horizons of a cohort request and enforces the probe budget: cohort days times horizon values.
	 *
	 * @return the horizons sorted, or an empty list for a daily request
	 */
	private static List<Integer> horizons(ActorFamily family, List<Integer> requested, ActorWindow window,
		int maxCohortProbes) {
		boolean hasHorizons = requested != null && !requested.isEmpty();
		if (family != ActorFamily.COHORT) {
			if (hasHorizons) {
				throw QueryErrors.invalid("horizon_days applies to cohort metrics only");
			}
			return List.of();
		}
		if (!hasHorizons) {
			throw QueryErrors.invalid("cohort metrics need at least one horizon_days value");
		}
		if (requested.stream().anyMatch((horizon) -> horizon == null || horizon < 1 || horizon > MAX_HORIZON_DAYS)) {
			throw QueryErrors.invalid("horizon_days must be integers from 1 to " + MAX_HORIZON_DAYS);
		}
		List<Integer> horizons = requested.stream().distinct().sorted().toList();
		long probes = window.dayCount() * horizons.size();
		if (probes > maxCohortProbes) {
			throw QueryErrors.invalid("the cohort request is over its limit of " + maxCohortProbes
				+ " cohort days times horizons; narrow the window or the horizons");
		}
		return horizons;
	}

	/**
	 * Checks the name of one event a request counts: it must be present and no longer than the event name column allows.
	 *
	 * @param field     the request field the name came from, for the message
	 * @param eventName the event name
	 * @return the name
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the name is missing or too long
	 */
	public static String requireEventName(String field, String eventName) {
		if (eventName == null || eventName.isBlank() || eventName.length() > MAX_EVENT_NAME_LENGTH) {
			throw QueryErrors.invalid(field + " must be from 1 to " + MAX_EVENT_NAME_LENGTH + " characters");
		}
		return eventName;
	}

	/**
	 * The kind's declared activity events. A kind that declares none counts every event.
	 */
	private static List<String> activityNames(ActorRules rules) {
		return rules.activity() == null ? List.of() : List.copyOf(rules.activity());
	}

	/**
	 * Resolves the event names that make an actor active. A stream counts its join and heartbeat events, which the kind's
	 * activity must count; a kind without streams counts its activity names, and an empty activity list counts every event.
	 */
	private static List<String> qualifyingNames(ActorRules rules, String streamId) {
		boolean hasStreams = rules.streams() != null && !rules.streams().isEmpty();
		if (!hasStreams) {
			if (streamId != null) {
				throw QueryErrors.invalid("this actor kind has no streams");
			}
			return activityNames(rules);
		}
		List<ActorRules.Stream> selected = rules.streams().stream()
			.filter((candidate) -> streamId == null || candidate.id().equals(streamId))
			.toList();
		if (selected.isEmpty()) {
			throw QueryErrors.invalid("unknown stream " + streamId);
		}
		// Without a stream, an actor is active on any of the kind's streams, so a backend player and a proxied
		// player both count, whichever layer reported them.
		List<String> names = new ArrayList<>();
		for (ActorRules.Stream stream : selected) {
			names.add(stream.join());
			names.add(stream.heartbeat());
		}
		boolean countedAsActivity = rules.activity() == null || rules.activity().isEmpty()
			|| rules.activity().containsAll(names);
		if (!countedAsActivity) {
			throw new IllegalStateException("streams of kind " + rules.kind() + " name events its activity does not count");
		}
		return names.stream().distinct().toList();
	}

	/**
	 * Validates the acquisition dimension: only cohort queries group by one, and it must be a first-touch dimension the
	 * kind's rules declare, so a caller cannot name an arbitrary property.
	 *
	 * @return the dimension, or {@code null} when the query is not grouped
	 */
	private static String acquisitionDimension(ActorRules rules, ActorFamily family, String dimension) {
		if (dimension == null) {
			return null;
		}
		if (family != ActorFamily.COHORT) {
			throw QueryErrors.invalid("acquisition_dimension applies to cohort metrics only");
		}
		if (!rules.declaresAcquisition(dimension)) {
			throw QueryErrors.invalid("acquisition_dimension must name a declared acquisition dimension of this actor kind");
		}
		return dimension;
	}

	/**
	 * Validates the selected acquisition group: it needs the dimension it belongs to, and a present group names a value.
	 *
	 * @return the selected group, or {@code null} when every group is selected
	 */
	private static ActorAcquisitionValue acquisitionValue(String dimension, ActorAcquisitionValue value) {
		if (value == null) {
			return null;
		}
		if (dimension == null) {
			throw QueryErrors.invalid("acquisition_value needs acquisition_dimension");
		}
		if (value.present() && (value.value() == null || value.value().isBlank())) {
			throw QueryErrors.invalid("acquisition_value.value must not be blank when present is true");
		}
		if (!value.present() && value.value() != null) {
			throw QueryErrors.invalid("acquisition_value.value must be left out when present is false");
		}
		return value;
	}

	/**
	 * @return the streams whose sessions carry backend activity; active time is only known for these
	 */
	private static List<String> activityStreamIds(ActorRules rules) {
		if (rules.streams() == null) {
			return List.of();
		}
		return rules.streams().stream()
			.filter((stream) -> stream.keys() != null && stream.keys().activity() != null)
			.map(ActorRules.Stream::id)
			.toList();
	}

	/**
	 * Validates the partition: a value needs a kind that declares a partition key, and the key must be a plain identifier.
	 *
	 * @return the partition key, or {@code null} when the kind has none
	 */
	private static String partitionKey(ActorRules rules, String partitionValue) {
		String key = rules.partition();
		if (partitionValue != null) {
			if (key == null) {
				throw QueryErrors.invalid("this actor kind has no partition");
			}
			if (partitionValue.isBlank()) {
				throw QueryErrors.invalid("the partition value must not be blank");
			}
		}
		if (key != null && !KEY_PATTERN.matcher(key).matches()) {
			throw new IllegalStateException("partition key " + key + " of kind " + rules.kind() + " is not an identifier");
		}
		return key;
	}

	/**
	 * Picks the first day a retained scan reads. The retention floor day is partial, so the scan starts the day after it,
	 * or at the first history day when retention has cut into history.
	 *
	 * @param anchorDay     the last day the answer is current at
	 * @param retentionDays the project's retention in days
	 * @param historyFrom   the first history day the snapshot keeps
	 * @return the first day the scan reads
	 */
	public static LocalDate scanFrom(LocalDate anchorDay, int retentionDays, LocalDate historyFrom) {
		LocalDate retentionFloor = anchorDay.minusDays(retentionDays);
		return retentionFloor.isBefore(historyFrom) ? historyFrom : retentionFloor.plusDays(1);
	}
}
