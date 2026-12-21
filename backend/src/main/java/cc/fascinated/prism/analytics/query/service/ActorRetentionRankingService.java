package cc.fascinated.prism.analytics.query.service;

import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.QuerySource;
import cc.fascinated.prism.analytics.query.dto.QueryColumn;
import cc.fascinated.prism.analytics.query.dto.QueryMetric;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.analytics.query.dto.QueryResponse;
import cc.fascinated.prism.analytics.query.dto.RetentionRankingResponse;
import cc.fascinated.prism.analytics.query.dto.RetentionRankingRow;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Ranks an actor kind's acquisition groups by the day 7 return of the players who entered in a range. The ranking is
 * computed and limited here, never in the client, so the response carries at most the requested rows.
 */
@Service
public class ActorRetentionRankingService {

	/** The rows a retention ranking returns when the caller names no limit. */
	public static final int DEFAULT_LIMIT = 10;

	/** The most rows a retention ranking returns. */
	public static final int MAX_LIMIT = 50;

	/** The retention horizon the ranking reports, in days. */
	private static final int HORIZON_DAYS = 7;

	private static final String ACQUISITION_STATE = "acquisition_state";
	private static final String TOTAL_STATE = "all";
	private static final String COHORT_SIZE = "cohort_size";
	private static final String RETENTION = "retention";
	private static final String IMMATURE_COHORTS = "immature_cohorts";

	private final AccessService accessService;
	private final ActorQueryService actorQueryService;

	/**
	 * Creates the service.
	 *
	 * @param accessService     checks the caller may view the project
	 * @param actorQueryService runs the cohort table query the ranking reads
	 */
	public ActorRetentionRankingService(AccessService accessService, ActorQueryService actorQueryService) {
		this.accessService = accessService;
		this.actorQueryService = actorQueryService;
	}

	/**
	 * Ranks the acquisition groups of an actor kind by day 7 return over a range, optionally narrowed to one server.
	 *
	 * @param userId             the caller; needs VIEW on the project
	 * @param projectId          the project to rank
	 * @param kind               the actor kind, which the project must enable
	 * @param acquisitionDimension the first-touch dimension to group by
	 * @param from               the inclusive start of the range
	 * @param to                 the exclusive end of the range
	 * @param serverScope        the server to narrow to, or {@code null} for the whole project
	 * @param limit              the most rows to return, or {@code null} for {@link #DEFAULT_LIMIT}
	 * @return the status, the coverage, and the ranked rows when the status is {@code ok}
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} for a bad range, a missing
	 *                       dimension, a limit outside 1 to {@link #MAX_LIMIT}, or a server the project does not have,
	 *                       400 {@code unknown_actor_kind} when the project does not enable the kind, 503
	 *                       {@code query_unavailable} when ClickHouse cannot answer
	 */
	public RetentionRankingResponse ranking(UUID userId, UUID projectId, String kind, String acquisitionDimension,
		Instant from, Instant to, String serverScope, Integer limit) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		ProjectView project = access.project();
		int rowLimit = rowLimit(limit);
		if (acquisitionDimension == null || acquisitionDimension.isBlank()) {
			throw QueryErrors.invalid("acquisition_dimension is required");
		}
		ActorQueryService.ActorQueryAnswer answer = actorQueryService.queryAnswer(project.getId(), project,
			request(kind, acquisitionDimension, from, to, serverScope));
		if (!"ok".equals(answer.status())) {
			return new RetentionRankingResponse(answer.status(), answer.response().coverage(), null);
		}
		List<RetentionRankingRow> rows = RetentionRanking.rank(groups(answer.response(), acquisitionDimension), rowLimit);
		return new RetentionRankingResponse("ok", answer.response().coverage(), rows);
	}

	/**
	 * Reads the row limit a caller asked for.
	 *
	 * @param limit the requested limit, or {@code null} for the default
	 * @return the limit, from 1 to {@link #MAX_LIMIT}
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the limit is outside that range
	 */
	static int rowLimit(Integer limit) {
		if (limit == null) {
			return DEFAULT_LIMIT;
		}
		if (limit < 1 || limit > MAX_LIMIT) {
			throw QueryErrors.invalid("limit must be from 1 to " + MAX_LIMIT);
		}
		return limit;
	}

	/**
	 * Builds the cohort table query the ranking reads.
	 *
	 * @param kind                 the actor kind
	 * @param acquisitionDimension the first-touch dimension to group by
	 * @param from                 the inclusive start of the range
	 * @param to                   the exclusive end of the range
	 * @param serverScope          the server to narrow to, or {@code null}
	 * @return the query request
	 */
	private static QueryRequest request(String kind, String acquisitionDimension, Instant from, Instant to,
		String serverScope) {
		return new QueryRequest(
			null, null, null, null, null, null, null,
			from.toString(), to.toString(), null,
			List.of(new QueryMetric(COHORT_SIZE, COHORT_SIZE, null, null),
				new QueryMetric(RETENTION, RETENTION, null, null)),
			null, null, null,
			QuerySource.ACTORS.wireName(),
			null, null, null,
			kind, null, List.of(HORIZON_DAYS), acquisitionDimension, null,
			null, null, null, null,
			serverScope, null, null, null, null);
	}

	/**
	 * Reads each acquisition group's cohort figures from the ranked query's table, leaving out the total row.
	 *
	 * @param response the cohort table answer
	 * @param dimension the first-touch dimension the answer groups by
	 * @return one entry per acquisition group
	 */
	private static List<RetentionRanking.GroupFigures> groups(QueryResponse response, String dimension) {
		List<QueryColumn> columns = response.columns() == null ? List.of() : response.columns();
		int groupIndex = indexOf(columns, acquisitionColumn(dimension));
		int stateIndex = indexOf(columns, ACQUISITION_STATE);
		int sizeIndex = indexOf(columns, COHORT_SIZE);
		int retentionIndex = indexOf(columns, RETENTION);
		int immatureIndex = indexOf(columns, IMMATURE_COHORTS);
		if (groupIndex < 0 || sizeIndex < 0 || retentionIndex < 0 || immatureIndex < 0) {
			return List.of();
		}
		List<RetentionRanking.GroupFigures> groups = new ArrayList<>();
		for (List<Object> row : response.rows() == null ? List.<List<Object>>of() : response.rows()) {
			if (stateIndex >= 0 && TOTAL_STATE.equals(row.get(stateIndex))) {
				continue;
			}
			groups.add(new RetentionRanking.GroupFigures(stringOf(row.get(groupIndex)), longOrNull(row.get(sizeIndex)),
				doubleOrNull(row.get(retentionIndex)), longOrNull(row.get(immatureIndex))));
		}
		return groups;
	}

	/**
	 * The column key of an acquisition dimension in a cohort answer.
	 *
	 * @param dimension the first-touch dimension
	 * @return the column key
	 */
	private static String acquisitionColumn(String dimension) {
		if ("horizon".equals(dimension) || ACQUISITION_STATE.equals(dimension)) {
			return "acquisition:" + dimension;
		}
		return dimension;
	}

	private static int indexOf(List<QueryColumn> columns, String key) {
		for (int index = 0; index < columns.size(); index++) {
			if (key.equals(columns.get(index).key())) {
				return index;
			}
		}
		return -1;
	}

	private static String stringOf(Object value) {
		return value == null ? "" : value.toString();
	}

	private static Double doubleOrNull(Object value) {
		return value instanceof Number number && Double.isFinite(number.doubleValue()) ? number.doubleValue() : null;
	}

	private static Long longOrNull(Object value) {
		return value instanceof Number number && Double.isFinite(number.doubleValue()) ? number.longValue() : null;
	}
}
