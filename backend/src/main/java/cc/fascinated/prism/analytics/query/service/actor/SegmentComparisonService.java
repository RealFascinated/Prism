package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.segment.SegmentComparisonSql;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.actor.ActorCoverageResponse;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.segment.SegmentComparison;
import cc.fascinated.prism.analytics.query.dto.segment.SegmentComparisonEvent;
import cc.fascinated.prism.analytics.query.dto.segment.SegmentComparisonRequest;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.common.time.UtcDays;
import cc.fascinated.prism.common.validation.PropertyKeys;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Answers the segment comparison of the actors source: the baseline of one UTC day, split into the actors who also sent a
 * split event that day ({@code matched}) and those who did not ({@code unmatched}), with each group's return on the seventh
 * day after and its mean connected time over days one to seven. A group below the minimum sample reports no return and no
 * mean.
 */
@Service
public class SegmentComparisonService {

	/** Longest property key a comparison may name, in characters. */
	private static final int MAX_PROPERTY_KEY_LENGTH = 64;

	/** Longest property value a comparison may name, in characters. */
	private static final int MAX_PROPERTY_VALUE_LENGTH = 256;

	/** The two groups every comparison reports, in response order. */
	private static final String MATCHED = "matched";
	private static final String UNMATCHED = "unmatched";

	private final ActorKindService actorKindService;
	private final PackRegistry packRegistry;
	private final QueryRunner queryRunner;
	private final QueryProperties queryProperties;
	private final ActorAnswerCoverageResolver coverageResolver;
	private final ServerScopeResolver serverScopeResolver;

	/**
	 * Creates the service.
	 *
	 * @param actorKindService    reads the enabled kinds and their rules
	 * @param packRegistry        supplies the project type's pack, which the plan is checked against
	 * @param queryRunner         runs the compiled statement
	 * @param queryProperties     the query limits
	 * @param coverageResolver    pins the actor snapshot and reports the answer's coverage
	 * @param serverScopeResolver resolves a {@code server_scope} to its server and the names routed to it
	 */
	public SegmentComparisonService(ActorKindService actorKindService, PackRegistry packRegistry, QueryRunner queryRunner,
		QueryProperties queryProperties, ActorAnswerCoverageResolver coverageResolver,
		ServerScopeResolver serverScopeResolver) {
		this.actorKindService = actorKindService;
		this.packRegistry = packRegistry;
		this.queryRunner = queryRunner;
		this.queryProperties = queryProperties;
		this.coverageResolver = coverageResolver;
		this.serverScopeResolver = serverScopeResolver;
	}

	/**
	 * Tells whether a request asks for a segment comparison.
	 *
	 * @param request the query
	 * @return true for a request with a {@code segment_comparison} object
	 */
	public static boolean handles(QueryRequest request) {
		return request.segmentComparison() != null;
	}

	/**
	 * Computes a segment comparison for a project the caller may view.
	 *
	 * @param projectId the authorised project, from the access check; the only scope the query reads
	 * @param project   the project row, which gives its type and retention
	 * @param request   the query; {@code actor_kind} names the kind and {@code server_scope} narrows it to one server
	 * @return the comparison, with the snapshot's coverage
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} for a request that breaks a limit or
	 *                      names a field the comparison does not take, 400 {@code unknown_actor_kind} when the project does
	 *                      not enable the kind, 503 {@code query_unavailable} when ClickHouse cannot answer
	 */
	public QueryResponse query(UUID projectId, ProjectView project, QueryRequest request) {
		long startedAt = System.nanoTime();
		String kindName = ActorQueryService.requireActorKind(request);
		ActorDistributionService.rejectUnsupportedFields(request);
		rejectOtherFields(request);
		SegmentComparisonRequest comparison = request.segmentComparison();
		LocalDate baselineDay = baselineDay(comparison.baselineDay());
		requireEvent("segment_comparison.baseline", comparison.baseline());
		requireEvent("segment_comparison.split", comparison.split());
		ActorRules rules = actorKindService.require(projectId, kindName);
		LocalDate outcomeDay = baselineDay.plusDays(SegmentComparisonSql.OUTCOME_DAY_OFFSET);
		ActorWindow window = new ActorWindow(baselineDay, outcomeDay);
		ActorPlan plan = ActorQueryCompiler.plan(projectId, packRegistry.require(project.getType()), rules,
			new ActorRequest(List.of(ActorMetric.DAU), null,
				ActorPartitions.select(this.serverScopeResolver, projectId, rules, request), window, List.of(), null, null),
			project.getRetentionDays(), this.queryProperties);

		ActorAnswerCoverageResolver.ActorAnswerCoverage answer = this.coverageResolver.resolve(projectId, project, kindName,
			window, plan);
		if (!answer.ready()) {
			return response(window, startedAt, answer.response(),
				new SegmentComparison(answer.status(), baselineDay.toString(), outcomeDay.toString(),
					ActorRetentionService.DEFAULT_MINIMUM_COHORT, List.of()));
		}
		// The outcome day and its connected time are only final once the watermark has passed the day after the outcome.
		if (answer.coverage().receiptUntil().isBefore(UtcDays.startOfDay(outcomeDay.plusDays(1)))) {
			return response(window, startedAt, answer.response(),
				new SegmentComparison("immature", baselineDay.toString(), outcomeDay.toString(),
					ActorRetentionService.DEFAULT_MINIMUM_COHORT, List.of()));
		}
		ActorScan scan = answer.scan();
		QuerySettings settings = ClickHouseQuerySettings.guardrails(this.queryProperties);
		ActorStatement statement = SegmentComparisonSql.statement(plan, scan, baselineDay, comparison.baseline(),
			comparison.split(), settings);
		QueryResult<ClickHouseRow> rows = this.queryRunner.run(statement);
		return response(window, startedAt, answer.response(), new SegmentComparison("ok", baselineDay.toString(),
			outcomeDay.toString(), ActorRetentionService.DEFAULT_MINIMUM_COHORT, groups(rows)));
	}

	/**
	 * Builds the two groups from the statement's rows. A group with no row has no actors, and a group below the minimum
	 * sample reports no return and no mean.
	 *
	 * @param rows one row per matched flag, with its size, returned count and connected total
	 * @return the matched group, then the unmatched group
	 */
	private static List<SegmentComparison.Group> groups(QueryResult<ClickHouseRow> rows) {
		int matchedColumn = rows.column("matched");
		int sizeColumn = rows.column("size");
		int returnedColumn = rows.column("returned");
		int connectedColumn = rows.column("connected_total");
		long matchedSize = 0;
		long matchedReturned = 0;
		long matchedConnected = 0;
		long unmatchedSize = 0;
		long unmatchedReturned = 0;
		long unmatchedConnected = 0;
		for (ClickHouseRow row : rows) {
			if (row.getLong(matchedColumn) == 1L) {
				matchedSize = row.getLong(sizeColumn);
				matchedReturned = row.getLong(returnedColumn);
				matchedConnected = row.getLong(connectedColumn);
			} else {
				unmatchedSize = row.getLong(sizeColumn);
				unmatchedReturned = row.getLong(returnedColumn);
				unmatchedConnected = row.getLong(connectedColumn);
			}
		}
		return List.of(group(MATCHED, matchedSize, matchedReturned, matchedConnected),
			group(UNMATCHED, unmatchedSize, unmatchedReturned, unmatchedConnected));
	}

	/**
	 * @return one group, with its return and mean connected time when the group reaches the minimum sample
	 */
	private static SegmentComparison.Group group(String name, long size, long returned, long connectedTotal) {
		if (size < ActorRetentionService.DEFAULT_MINIMUM_COHORT) {
			return new SegmentComparison.Group(name, size, null, null, null, "suppressed");
		}
		return new SegmentComparison.Group(name, size, returned, (double) returned / size,
			(double) connectedTotal / size, "ok");
	}

	/**
	 * Reads the baseline day, which must be a UTC day written as {@code YYYY-MM-DD}.
	 *
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the day is missing or malformed
	 */
	private static LocalDate baselineDay(String value) {
		if (value == null) {
			throw QueryErrors.invalid("segment_comparison.baseline_day is required");
		}
		try {
			return LocalDate.parse(value);
		} catch (DateTimeParseException exception) {
			throw QueryErrors.invalid("segment_comparison.baseline_day must be a UTC day as YYYY-MM-DD");
		}
	}

	/**
	 * Checks one event of the comparison: its name, and a property and value that come together.
	 *
	 * @param field the request field the event came from, for the message
	 * @param event the event
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the event is missing or malformed
	 */
	private static void requireEvent(String field, SegmentComparisonEvent event) {
		if (event == null) {
			throw QueryErrors.invalid(field + " is required");
		}
		ActorQueryCompiler.requireEventName(field + ".event_name", event.eventName());
		if ((event.property() == null) != (event.value() == null)) {
			throw QueryErrors.invalid(field + " needs property and value together, or neither");
		}
		if (event.property() == null) {
			return;
		}
		if (!PropertyKeys.isValid(event.property(), MAX_PROPERTY_KEY_LENGTH)) {
			throw QueryErrors.invalid(field + ".property must be a key of letters, digits and underscores");
		}
		if (event.value().isEmpty() || event.value().length() > MAX_PROPERTY_VALUE_LENGTH) {
			throw QueryErrors.invalid(field + ".value must be from 1 to " + MAX_PROPERTY_VALUE_LENGTH + " characters");
		}
	}

	/**
	 * Rejects the fields a segment comparison does not take. Its inputs are the kind, the baseline and the split, and an
	 * optional {@code server_scope}.
	 *
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} naming the first field not accepted
	 */
	private static void rejectOtherFields(QueryRequest request) {
		if (request.filters() != null && !request.filters().isEmpty()) {
			throw QueryErrors.invalid("filters are not available with segment_comparison; use server_scope");
		}
		if (request.stream() != null) {
			throw QueryErrors.invalid("stream is not available with segment_comparison");
		}
		if (request.segment() != null) {
			throw QueryErrors.invalid("segment is not available with segment_comparison");
		}
		if (request.distribution() != null) {
			throw QueryErrors.invalid("distribution cannot be combined with segment_comparison");
		}
		if (request.sample() != null) {
			throw QueryErrors.invalid("sample cannot be combined with segment_comparison");
		}
	}

	/**
	 * Builds the response, which carries the comparison in its own field and no series or table.
	 */
	private static QueryResponse response(ActorWindow window, long startedAt, ActorCoverageResponse coverage,
		SegmentComparison comparison) {
		long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
		return new QueryResponse(UtcDays.startOfDay(window.firstDay()), UtcDays.startOfDay(window.lastDay().plusDays(1)),
			elapsedMs, null, null, null, null, null, null, null, null, null, coverage, null, null, null, null, null,
			comparison, null);
	}
}
