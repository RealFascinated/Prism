package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.dto.PlayerSearchResult;
import cc.fascinated.prism.analytics.actor.dto.ActorProfileActivity;
import cc.fascinated.prism.analytics.actor.dto.ActorProfileResponse;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorTraitRow;
import cc.fascinated.prism.analytics.actor.repository.ActorTraitRepository;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSessionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.service.ActorAnswerCoverageResolver;
import cc.fascinated.prism.analytics.query.service.ActorAnswerCoverageResolver.ActorAnswerCoverage;
import cc.fascinated.prism.analytics.query.service.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.QueryRunner;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads an actor's latest trait snapshot from Postgres and its session activity from the replayed sessions in
 * ClickHouse. The stored traits already leave out the bookkeeping keys, so the profile is returned as stored.
 */
@Service
public class ActorProfileService {

	private static final TypeReference<Map<String, Object>> TRAITS_TYPE = new TypeReference<>() {
	};

	private final AccessService accessService;
	private final ActorKindService actorKindService;
	private final ActorTraitRepository actorTraitRepository;
	private final QueryRunner queryRunner;
	private final ObjectMapper objectMapper;
	private final ActorAnswerCoverageResolver coverageResolver;
	private final QueryProperties queryProperties;
	private final IngestProperties ingestProperties;
	private final Clock clock;

	public ActorProfileService(AccessService accessService, ActorKindService actorKindService,
		ActorTraitRepository actorTraitRepository, QueryRunner queryRunner, ObjectMapper objectMapper,
		ActorAnswerCoverageResolver coverageResolver, QueryProperties queryProperties, IngestProperties ingestProperties,
		Clock clock) {
		this.accessService = accessService;
		this.actorKindService = actorKindService;
		this.actorTraitRepository = actorTraitRepository;
		this.queryRunner = queryRunner;
		this.objectMapper = objectMapper;
		this.coverageResolver = coverageResolver;
		this.queryProperties = queryProperties;
		this.ingestProperties = ingestProperties;
		this.clock = clock;
	}

	public List<PlayerSearchResult> searchPlayers(UUID userId, UUID projectId, String query) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		UUID authorisedProjectId = access.project().getId();
		String term = query.strip();
		if (term.isEmpty() || term.length() > 64) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_player_search", "Enter 1 to 64 characters");
		}
		if (!actorKindService.resolve(authorisedProjectId, List.of("player")).containsKey("player")) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "unknown_actor_kind", "Players are not enabled for this project");
		}
		return actorTraitRepository.searchPlayers(authorisedProjectId, term);
	}

	/**
	 * Returns the latest trait snapshot of an actor, with its session activity as of now.
	 *
	 * @param userId    the caller
	 * @param projectId the project; the caller needs VIEW on it
	 * @param kind      the actor kind, which the project must enable
	 * @param actorId   the actor's id within the kind
	 * @return the observed time of the snapshot, its traits, and the activity of the actor, which is absent when the
	 *         actor has no sessions
	 * @throws ApiException 404 {@code project_not_found} when the caller cannot see the project, 404
	 *                      {@code actor_profile_not_found} when no snapshot is stored for the actor, 400
	 *                      {@code invalid_actor_profile} for a bad id, 400 {@code unknown_actor_kind} when the project
	 *                      does not enable the kind, 503 {@code query_unavailable} when ClickHouse cannot answer
	 */
	public ActorProfileResponse profile(UUID userId, UUID projectId, String kind, String actorId) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		ProjectView project = access.project();
		UUID authorisedProjectId = project.getId();
		if (actorId.isEmpty() || actorId.length() > ingestProperties.maxStringLength()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_actor_profile",
				"id must be 1 to " + ingestProperties.maxStringLength() + " characters");
		}
		ActorRules rules = actorKindService.resolve(authorisedProjectId, List.of(kind)).get(kind);
		if (rules == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "unknown_actor_kind", "actor_kind is not enabled for this project");
		}
		ActorTraitRow trait = actorTraitRepository.findByProjectIdAndActorKindAndActorId(authorisedProjectId, kind, actorId)
			.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "actor_profile_not_found",
				"No profile is stored for this actor"));
		return new ActorProfileResponse(trait.getObservedAt(), readTraits(trait.getTraits()),
			activity(project, rules, actorId, clock.instant()));
	}

	/**
	 * Reads the actor's sessions over the project's retained history, as of the instant, from the kind's pinned
	 * snapshot. Sessions that start after the instant are left out and a session running at it is cut there. A snapshot that cannot answer yet gives an activity with its status and no figures.
	 *
	 * @param project the project, which gives its retention
	 * @param rules   the published rules of the actor's kind
	 * @param actorId the actor
	 * @param asOf    the instant the activity is read at
	 * @return the activity, or {@code null} when the actor has no sessions
	 */
	private ActorProfileActivity activity(ProjectView project, ActorRules rules, String actorId, Instant asOf) {
		LocalDate asOfDay = LocalDate.ofInstant(asOf, ZoneOffset.UTC);
		ActorWindow window = new ActorWindow(asOfDay.minusDays(project.getRetentionDays()), asOfDay);
		ActorPlan plan = ActorQueryCompiler.planProfileActivity(project.getId(), rules, actorId, window,
			project.getRetentionDays());
		ActorAnswerCoverage answer = coverageResolver.resolve(project.getId(), project, rules.kind(), window, plan);
		if (!answer.ready()) {
			return new ActorProfileActivity(answer.status(), null, null, null, null, null);
		}
		ActorStatement statement = ActorSessionSql.activity(plan, answer.scan(), asOf, ClickHouseQuerySettings.guardrails(
			queryProperties.maxExecutionTime(), queryProperties.maxMemoryUsage(), queryProperties.maxRowsToRead()));
		ClickHouseRow row = queryRunner.run(statement).getFirst();
		long sessions = row.getLong("sessions");
		if (sessions == 0) {
			return null;
		}
		return new ActorProfileActivity("ok", Instant.ofEpochMilli(row.getLong("first_seen_ms")),
			Instant.ofEpochMilli(row.getLong("last_seen_ms")), sessions, row.getLong("connected_ms"),
			row.hasValue("active_ms") ? row.getLong("active_ms") : null);
	}

	/**
	 * Reads a stored snapshot's JSON object into a mutable map, keeping the order of its keys.
	 *
	 * @param traitsJson the snapshot's traits as stored
	 * @return the traits as a map
	 * @throws IllegalStateException when the stored traits are not a JSON object
	 */
	private Map<String, Object> readTraits(String traitsJson) {
		try {
			return objectMapper.readValue(traitsJson, TRAITS_TYPE);
		} catch (JacksonException exception) {
			throw new IllegalStateException("Stored actor traits cannot be read", exception);
		}
	}
}
