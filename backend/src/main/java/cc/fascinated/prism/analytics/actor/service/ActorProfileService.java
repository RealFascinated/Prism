package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.dto.ActorProfileActivity;
import cc.fascinated.prism.analytics.actor.dto.ActorProfileResponse;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.ingest.validation.ActorContextValidator;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorProfileCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSessionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorWindow;
import cc.fascinated.prism.analytics.query.compiler.actor.CompiledActorProfile;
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
 * Reads an actor's trait profile as of a time from the snapshot events in ClickHouse, and its session activity from the
 * replayed sessions. The profile is the newest retained snapshot in full; the revision, the ingest layer and the
 * partition key are bookkeeping and are left out of the traits.
 */
@Service
public class ActorProfileService {

	private static final TypeReference<Map<String, Object>> TRAITS_TYPE = new TypeReference<>() {
	};

	private final AccessService accessService;
	private final ActorKindService actorKindService;
	private final ActorProfileCompiler compiler;
	private final QueryRunner queryRunner;
	private final ObjectMapper objectMapper;
	private final ActorAnswerCoverageResolver coverageResolver;
	private final QueryProperties queryProperties;
	private final Clock clock;

	public ActorProfileService(AccessService accessService, ActorKindService actorKindService,
		ActorProfileCompiler compiler, QueryRunner queryRunner, ObjectMapper objectMapper,
		ActorAnswerCoverageResolver coverageResolver, QueryProperties queryProperties, Clock clock) {
		this.accessService = accessService;
		this.actorKindService = actorKindService;
		this.compiler = compiler;
		this.queryRunner = queryRunner;
		this.objectMapper = objectMapper;
		this.coverageResolver = coverageResolver;
		this.queryProperties = queryProperties;
		this.clock = clock;
	}

	/**
	 * Returns the newest retained trait snapshot of an actor at or before an instant. Snapshots dated after the current
	 * time are never used, even when {@code at} is later.
	 *
	 * @param userId    the caller
	 * @param projectId the project; the caller needs VIEW on it
	 * @param kind      the actor kind, which the project must enable
	 * @param actorId   the actor's id within the kind
	 * @param at        the instant to read the profile at, or {@code null} for now
	 * @return the observed time of the snapshot, its traits without the revision and partition key, and the activity of
	 *         the actor, which is absent when the actor has no sessions
	 * @throws ApiException 404 {@code project_not_found} when the caller cannot see the project, 404
	 *                      {@code actor_profile_not_found} when no retained snapshot is at or before the instant, 400
	 *                      {@code invalid_actor_profile} for a bad id, 400 {@code unknown_actor_kind} when the project
	 *                      does not enable the kind, 503 {@code query_unavailable} when ClickHouse cannot answer
	 */
	public ActorProfileResponse profile(UUID userId, UUID projectId, String kind, String actorId, Instant at) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		ProjectView project = access.project();
		UUID authorisedProjectId = project.getId();
		Instant now = clock.instant();
		Instant asOf = at == null || at.isAfter(now) ? now : at;
		CompiledActorProfile compiled = compiler.compile(authorisedProjectId, kind, actorId, asOf);
		ActorRules rules = actorKindService.resolve(authorisedProjectId, List.of(kind)).get(kind);
		if (rules == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "unknown_actor_kind", "actor_kind is not enabled for this project");
		}
		ClickHouseRow row = queryRunner.run(compiled.sql(), compiled.parameters(), Map.of()).getFirst();
		if (row.getLong(ActorProfileCompiler.MATCHED_COLUMN) == 0) {
			throw new ApiException(HttpStatus.NOT_FOUND, "actor_profile_not_found",
				"No profile is stored for this actor at that time");
		}
		Map<String, Object> traits = readTraits(row.getString(ActorProfileCompiler.TRAITS_COLUMN));
		traits.remove(ActorContextValidator.TRAIT_REVISION_KEY);
		traits.remove(ActorContextValidator.LAYER_KEY);
		if (rules.partition() != null) {
			traits.remove(rules.partition());
		}
		return new ActorProfileResponse(Instant.ofEpochMilli(row.getLong(ActorProfileCompiler.OBSERVED_AT_COLUMN)),
			traits, activity(project, rules, actorId, asOf));
	}

	/**
	 * Reads the actor's sessions over the project's retained history, as of the instant, from the kind's pinned
	 * snapshot. Sessions that start after the instant are left out and a session running at it is cut there. A snapshot that cannot answer yet gives an activity with its status and no figures.
	 *
	 * @param project the project, which gives its retention
	 * @param rules   the published rules of the actor's kind
	 * @param actorId the actor
	 * @param asOf    the instant the profile is read at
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
	 * Reads a snapshot's JSON object into a mutable map, keeping the order of its keys.
	 *
	 * @param traitsJson the snapshot's properties as stored
	 * @return the properties as a map
	 * @throws IllegalStateException when the stored properties are not a JSON object
	 */
	private Map<String, Object> readTraits(String traitsJson) {
		try {
			return objectMapper.readValue(traitsJson, TRAITS_TYPE);
		} catch (JacksonException exception) {
			throw new IllegalStateException("Stored actor traits cannot be read", exception);
		}
	}
}
