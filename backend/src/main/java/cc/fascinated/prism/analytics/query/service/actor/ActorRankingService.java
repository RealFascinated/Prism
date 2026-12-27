package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorTraitRow;
import cc.fascinated.prism.analytics.actor.repository.ActorTraitRepository;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.session.ActorSessionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.activity.PlaytimeRankingResponse;
import cc.fascinated.prism.analytics.query.dto.activity.PlaytimeRankingRow;
import cc.fascinated.prism.analytics.query.service.actor.ActorAnswerCoverageResolver.ActorAnswerCoverage;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import cc.fascinated.prism.analytics.query.service.execution.QueryRunner;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Ranks an actor kind by the connected time of its sessions over a range, longest first. Each answer reads one pinned
 * snapshot and reports its coverage; a ranking the snapshot cannot give yet has no rows.
 */
@Service
public class ActorRankingService {

	/** The rows a ranking returns when the caller names no limit. */
	public static final int DEFAULT_LIMIT = 50;

	/** The most rows a ranking returns. */
	public static final int MAX_LIMIT = 50;

	/** The snapshot trait that holds an actor's name. */
	private static final String PLAYER_NAME_TRAIT = "player_name";

	private final AccessService accessService;
	private final ActorKindService actorKindService;
	private final PackRegistry packRegistry;
	private final QueryRunner queryRunner;
	private final QueryProperties queryProperties;
	private final ActorAnswerCoverageResolver coverageResolver;
	private final ServerScopeResolver serverScopeResolver;
	private final ActorTraitRepository actorTraitRepository;
	private final ObjectMapper objectMapper;

	/**
	 * Creates the service.
	 *
	 * @param accessService       checks the caller may view the project
	 * @param actorKindService    reads the enabled kinds and their rules
	 * @param packRegistry        supplies the project type's packs
	 * @param queryRunner         runs the compiled statements
	 * @param queryProperties     the query limits
	 * @param coverageResolver    pins the actor snapshot and reports the answer's coverage
	 * @param serverScopeResolver resolves a server to its partition
	 * @param actorTraitRepository reads the actors' latest snapshots
	 * @param objectMapper        reads the snapshots' traits
	 */
	public ActorRankingService(AccessService accessService, ActorKindService actorKindService, PackRegistry packRegistry,
		QueryRunner queryRunner, QueryProperties queryProperties, ActorAnswerCoverageResolver coverageResolver,
		ServerScopeResolver serverScopeResolver, ActorTraitRepository actorTraitRepository, ObjectMapper objectMapper) {
		this.accessService = accessService;
		this.actorKindService = actorKindService;
		this.packRegistry = packRegistry;
		this.queryRunner = queryRunner;
		this.queryProperties = queryProperties;
		this.coverageResolver = coverageResolver;
		this.serverScopeResolver = serverScopeResolver;
		this.actorTraitRepository = actorTraitRepository;
		this.objectMapper = objectMapper;
	}

	/**
	 * Ranks the actors of a kind by connected time over a range, optionally narrowed to one server.
	 *
	 * @param userId      the caller; needs VIEW on the project
	 * @param projectId   the project to rank
	 * @param kind        the actor kind, which the project must enable
	 * @param from        the inclusive start of the range
	 * @param to          the exclusive end of the range
	 * @param serverScope the server to narrow to, or {@code null} for the whole project
	 * @param limit       the most rows to return, or {@code null} for {@link #DEFAULT_LIMIT}
	 * @return the status, the coverage, and the rows when the status is {@code ok}
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} for a bad range, a limit outside
	 *                      1 to {@link #MAX_LIMIT}, or a server the project does not have, 400 {@code unknown_actor_kind}
	 *                      when the project does not enable the kind, 503 {@code query_unavailable} when ClickHouse cannot answer
	 */
	public PlaytimeRankingResponse ranking(UUID userId, UUID projectId, String kind, Instant from, Instant to,
		String serverScope, Integer limit) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		ProjectView project = access.project();
		UUID authorisedProjectId = project.getId();
		int rowLimit = rowLimit(limit, DEFAULT_LIMIT);
		ActorRules rules = actorKindService.require(authorisedProjectId, kind);
		ActorWindow window = ActorQueryService.windowOf(from, to);
		ActorPlan plan = ActorQueryCompiler.plan(authorisedProjectId, packRegistry.require(project.getType()), rules,
			new ActorRequest(List.of(ActorMetric.SESSIONS), null,
				ActorPartitions.selectServer(serverScopeResolver, authorisedProjectId, serverScope), window, List.of(), null,
				null),
			project.getRetentionDays(), queryProperties);
		ActorAnswerCoverage answer = coverageResolver.resolve(authorisedProjectId, project, kind, window, plan);
		if (!answer.ready()) {
			return new PlaytimeRankingResponse(answer.status(), answer.response(), null);
		}
		ActorStatement statement = ActorSessionSql.ranking(plan, answer.scan(), rowLimit,
			ClickHouseQuerySettings.guardrails(queryProperties));
		QueryResult<ClickHouseRow> records = queryRunner.run(statement);
		int actorIdColumn = records.column("actor_id");
		int sessions = records.column("sessions");
		int connectedMs = records.column("connected_ms");
		int activeMs = records.findColumn("active_ms");
		Map<String, String> names = playerNames(authorisedProjectId, kind, records, actorIdColumn);
		List<PlaytimeRankingRow> rows = records.stream().map((record) -> {
			String actorId = record.getString(actorIdColumn);
			return new PlaytimeRankingRow(actorId, names.get(actorId), record.getLong(sessions),
				record.getLong(connectedMs), record.hasValue(activeMs) ? record.getLong(activeMs) : null);
		}).toList();
		return new PlaytimeRankingResponse(answer.status(), answer.response(), rows);
	}

	/**
	 * Reads the row limit a caller asked for.
	 *
	 * @param limit the requested limit, or {@code null} for the default
	 * @param defaultLimit the limit to use when the caller names none
	 * @return the limit, from 1 to {@link #MAX_LIMIT}
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the limit is outside that range
	 */
	static int rowLimit(Integer limit, int defaultLimit) {
		if (limit == null) {
			return defaultLimit;
		}
		if (limit < 1 || limit > MAX_LIMIT) {
			throw QueryErrors.invalid("limit must be from 1 to " + MAX_LIMIT);
		}
		return limit;
	}

	/**
	 * Reads the names of the ranked actors from their latest snapshots, in one query.
	 *
	 * @param projectId     the authorised project
	 * @param kind          the actor kind
	 * @param records       the ranked rows
	 * @param actorIdColumn the position of the actor id in the ranked rows
	 * @return the name of each actor that has a {@code player_name} trait, keyed by actor id
	 */
	private Map<String, String> playerNames(UUID projectId, String kind, List<ClickHouseRow> records, int actorIdColumn) {
		Map<String, String> names = new HashMap<>();
		if (records.isEmpty()) {
			return names;
		}
		List<String> actorIds = records.stream().map((record) -> record.getString(actorIdColumn)).toList();
		for (ActorTraitRow trait : actorTraitRepository.findByProjectIdAndActorKindAndActorIdIn(projectId, kind, actorIds)) {
			JsonNode name = readTraits(trait.getTraits()).get(PLAYER_NAME_TRAIT);
			if (name != null && name.isString()) {
				names.put(trait.getActorId(), name.asString());
			}
		}
		return names;
	}

	/**
	 * Reads a snapshot's JSON object.
	 *
	 * @throws IllegalStateException when the stored traits are not readable JSON
	 */
	private JsonNode readTraits(String traitsJson) {
		try {
			return this.objectMapper.readTree(traitsJson);
		} catch (JacksonException exception) {
			throw new IllegalStateException("Stored actor traits cannot be read", exception);
		}
	}
}
