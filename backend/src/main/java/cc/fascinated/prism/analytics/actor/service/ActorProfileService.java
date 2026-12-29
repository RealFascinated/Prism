package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.dto.ActorProfileActivity;
import cc.fascinated.prism.analytics.actor.dto.ActorProfileResponse;
import cc.fascinated.prism.analytics.actor.dto.PlayerSearchResult;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorTraitRow;
import cc.fascinated.prism.analytics.actor.repository.ActorTraitRepository;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.service.actor.ActorAnswerCoverageResolver.ActorAnswerCoverage;
import cc.fascinated.prism.analytics.query.service.actor.ActorAnswerCoverageResolver;
import cc.fascinated.prism.analytics.query.service.actor.ActorPlaytimeReader;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
	private final ActorPlaytimeReader playtimeReader;
	private final ObjectMapper objectMapper;
	private final ActorAnswerCoverageResolver coverageResolver;
	private final IngestProperties ingestProperties;
	private final Clock clock;

	public ActorProfileService(AccessService accessService, ActorKindService actorKindService,
		ActorTraitRepository actorTraitRepository, ActorPlaytimeReader playtimeReader, ObjectMapper objectMapper,
		ActorAnswerCoverageResolver coverageResolver, IngestProperties ingestProperties,
		Clock clock) {
		this.accessService = accessService;
		this.actorKindService = actorKindService;
		this.actorTraitRepository = actorTraitRepository;
		this.playtimeReader = playtimeReader;
		this.objectMapper = objectMapper;
		this.coverageResolver = coverageResolver;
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
	 * @return the observed time of the snapshot and its traits, both empty for an actor that never sent any, and the
	 *         activity of the actor, which is absent when the actor has no sessions
	 * @throws ApiException 404 {@code project_not_found} when the caller cannot see the project, 404
	 *                      {@code actor_profile_not_found} when the actor has neither a snapshot nor a session, 400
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
		ActorRules rules = actorKindService.require(authorisedProjectId, kind);
		Optional<ActorTraitRow> trait = actorTraitRepository.findByProjectIdAndActorKindAndActorId(authorisedProjectId, kind,
			actorId);
		ActorProfileActivity activity = activity(project, rules, actorId);
		if (trait.isEmpty() && activity == null) {
			throw new ApiException(HttpStatus.NOT_FOUND, "actor_profile_not_found", "No profile exists for this actor");
		}
		return new ActorProfileResponse(trait.map(ActorTraitRow::getObservedAt).orElse(null),
			trait.map((row) -> readTraits(row.getTraits())).orElse(Map.of()), activity);
	}

	/**
	 * Reads the actor's sessions over the project's retained history from the kind's pinned snapshot. A snapshot that
	 * cannot answer yet gives an activity with its status and no figures.
	 *
	 * @param project the project, which gives its retention
	 * @param rules   the published rules of the actor's kind
	 * @param actorId the actor
	 * @return the activity, or {@code null} when the actor has no sessions
	 */
	private ActorProfileActivity activity(ProjectView project, ActorRules rules, String actorId) {
		LocalDate today = LocalDate.now(clock);
		ActorWindow window = new ActorWindow(today.minusDays(project.getRetentionDays()), today);
		ActorAnswerCoverage answer = coverageResolver.resolve(project.getId(), rules.kind(), window,
			(snapshotRules) -> ActorQueryCompiler.planProfileActivity(project.getId(), snapshotRules, actorId, window,
				project.getRetentionDays()));
		if (!answer.ready()) {
			return new ActorProfileActivity(answer.status(), null, null, null, null, null);
		}
		return playtimeReader.read(answer.plan(), answer.scan(), 1).stream().findFirst()
			.map((playtime) -> new ActorProfileActivity("ok", Instant.ofEpochMilli(playtime.firstSeenMs()),
				Instant.ofEpochMilli(playtime.lastSeenMs()), playtime.sessions(), playtime.connectedMs(), playtime.activeMs()))
			.orElse(null);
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
