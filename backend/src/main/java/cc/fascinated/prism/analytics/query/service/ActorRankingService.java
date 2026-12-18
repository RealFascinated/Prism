package cc.fascinated.prism.analytics.query.service;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorProfileCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorRequest;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSessionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.CompiledActorProfile;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.PlaytimeRankingResponse;
import cc.fascinated.prism.analytics.query.dto.PlaytimeRankingRow;
import cc.fascinated.prism.analytics.query.service.ActorAnswerCoverageResolver.ActorAnswerCoverage;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import java.time.Clock;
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
	private final ActorProfileCompiler profileCompiler;
	private final ObjectMapper objectMapper;
	private final Clock clock;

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
	 * @param profileCompiler     compiles the lookup of the actors' newest snapshots
	 * @param objectMapper        reads the snapshots' traits
	 * @param clock               the clock that caps the names at the current time
	 */
	public ActorRankingService(AccessService accessService, ActorKindService actorKindService, PackRegistry packRegistry,
		QueryRunner queryRunner, QueryProperties queryProperties, ActorAnswerCoverageResolver coverageResolver,
		ServerScopeResolver serverScopeResolver, ActorProfileCompiler profileCompiler, ObjectMapper objectMapper,
		Clock clock) {
		this.accessService = accessService;
		this.actorKindService = actorKindService;
		this.packRegistry = packRegistry;
		this.queryRunner = queryRunner;
		this.queryProperties = queryProperties;
		this.coverageResolver = coverageResolver;
		this.serverScopeResolver = serverScopeResolver;
		this.profileCompiler = profileCompiler;
		this.objectMapper = objectMapper;
		this.clock = clock;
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
		int rowLimit = rowLimit(limit);
		ActorRules rules = actorKindService.resolve(authorisedProjectId, List.of(kind)).get(kind);
		if (rules == null) {
			throw ActorQueryService.unknownActorKind();
		}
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
			ClickHouseQuerySettings.guardrails(queryProperties.maxExecutionTime(), queryProperties.maxMemoryUsage(),
				queryProperties.maxRowsToRead()));
		QueryResult<ClickHouseRow> records = queryRunner.run(statement);
		int actorIdColumn = records.column("actor_id");
		int sessions = records.column("sessions");
		int connectedMs = records.column("connected_ms");
		int activeMs = records.findColumn("active_ms");
		Map<String, String> names = playerNames(authorisedProjectId, kind, records, actorIdColumn, nameAsOf(to));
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
	 * Reads the names of the ranked actors from their newest snapshot as of the range end, capped at the current time.
	 *
	 * @param projectId     the authorised project
	 * @param kind          the actor kind
	 * @param records       the ranked rows
	 * @param actorIdColumn the position of the actor id in the ranked rows
	 * @param to            the instant the names are read at
	 * @return the name of each actor that has a {@code player_name} trait, keyed by actor id
	 */
	private Map<String, String> playerNames(UUID projectId, String kind, List<ClickHouseRow> records, int actorIdColumn,
		Instant to) {
		Map<String, String> names = new HashMap<>();
		if (records.isEmpty()) {
			return names;
		}
		List<String> actorIds = records.stream().map((record) -> record.getString(actorIdColumn)).toList();
		CompiledActorProfile compiled = profileCompiler.compileLatestTraits(projectId, kind, actorIds, to);
		QueryResult<ClickHouseRow> traits = queryRunner.run(compiled.sql(), compiled.parameters(), Map.of());
		int traitsColumn = traits.column(ActorProfileCompiler.TRAITS_COLUMN);
		int traitActorIdColumn = traits.column("actor_id");
		for (ClickHouseRow row : traits) {
			JsonNode name = readTraits(row.getString(traitsColumn)).get(PLAYER_NAME_TRAIT);
			if (name != null && name.isString()) {
				names.put(row.getString(traitActorIdColumn), name.asString());
			}
		}
		return names;
	}

	/**
	 * @return the range end, capped at the current time, which is the instant the names are read at
	 */
	private Instant nameAsOf(Instant to) {
		Instant now = this.clock.instant();
		return to.isAfter(now) ? now : to;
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
