package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.dto.ActorKindRequest;
import cc.fascinated.prism.analytics.actor.dto.ActorKindResponse;
import cc.fascinated.prism.analytics.actor.dto.ActorPresetResponse;
import cc.fascinated.prism.analytics.actor.model.ActorBackfillTarget;
import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorKindRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorMaintenance;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.service.AuditService;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Enables actor kinds for a project and stages edits to their rules. Enabling a kind copies a preset the project type
 * offers or validates a complete rules object against the pack's event catalogue. An edit to an enabled kind is only
 * staged: the published rules stay in force until the kind's rebuild completes. Every write is a compare-and-set on the
 * kind's revision, so of several concurrent writes exactly one applies and the others report a conflict.
 * <p>
 * Ingest requirements of an enabled kind (its identity field, partition, key kinds and required keys) never change
 * between revisions, and a preset's requirements can never be weakened by a custom rules object.
 */
@Service
public class ActorKindService {

	/** The preset every project has enabled from creation, see {@link #ensureGeneric}. */
	public static final String GENERIC_PRESET_ID = "generic";

	/** The revision a kind is published at when it is enabled. */
	private static final long FIRST_REVISION = 1;

	private final ActorKindRepository actorKindRepository;
	private final AccessService accessService;
	private final PackRegistry packRegistry;
	private final AuditService auditService;
	private final ActorActivityNames actorActivityNames;
	private final ObjectMapper objectMapper;

	/**
	 * Builds the service. Rules are read with a mapper that rejects unknown fields, so a misspelled key fails instead of
	 * being dropped.
	 *
	 * @param actorKindRepository reads and writes the enabled kinds
	 * @param accessService decides who may view or change the project
	 * @param packRegistry the project types and their presets
	 * @param auditService records settings changes
	 * @param actorActivityNames publishes the activity names that gate the actor_day view
	 * @param objectMapper the application mapper, rebuilt with strict reading
	 */
	public ActorKindService(ActorKindRepository actorKindRepository, AccessService accessService,
		PackRegistry packRegistry, AuditService auditService, ActorActivityNames actorActivityNames,
		ObjectMapper objectMapper) {
		this.actorKindRepository = actorKindRepository;
		this.accessService = accessService;
		this.packRegistry = packRegistry;
		this.auditService = auditService;
		this.actorActivityNames = actorActivityNames;
		this.objectMapper = objectMapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
	}

	/**
	 * Enables the generic actor kind for a project, if it is not enabled yet. Every project has it from creation, so it
	 * is never disabled and needs no other path.
	 *
	 * @param projectId the project to provision
	 */
	@Transactional
	public void ensureGeneric(UUID projectId) {
		enablePreset(projectId, packRegistry.require(PackRegistry.DEFAULT_TYPE).presets().get(GENERIC_PRESET_ID));
	}

	/**
	 * Enables the kinds a new project starts with: the generic kind, then the presets its type enables by default. Runs in
	 * the transaction that creates the project, so the project never exists without the kinds its pages query.
	 *
	 * @param projectId the new project
	 * @param pack the type the project was created with
	 */
	@Transactional
	public void enableDefaults(UUID projectId, ProjectPack pack) {
		ensureGeneric(projectId);
		for (String presetId : pack.defaultPresets()) {
			enablePreset(projectId, pack.presets().get(presetId));
		}
	}

	private void enablePreset(UUID projectId, ActorRules preset) {
		if (actorKindRepository.insertIfAbsent(projectId, preset.kind(), writeRules(preset)) == 1) {
			actorActivityNames.publish(projectId, preset.kind(), FIRST_REVISION, preset);
		}
	}

	/**
	 * Lists every enabled kind of a live project with its retention, the input of the {@code actor_day} backfill.
	 *
	 * @return the backfill targets
	 */
	@Transactional(readOnly = true)
	public List<ActorBackfillTarget> backfillTargets() {
		return actorKindRepository.findBackfillTargets();
	}

	/**
	 * Lists the presets the project's type offers.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @return the offered presets in pack order
	 * @throws ApiException 404 {@code project_not_found} when the caller cannot see the project
	 */
	@Transactional(readOnly = true)
	public List<ActorPresetResponse> listPresets(UUID userId, UUID projectId) {
		ProjectAccess access = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		return packRegistry.require(access.project().getType()).presets().entrySet().stream()
			.map((preset) -> ActorPresetResponse.of(preset.getKey(), preset.getValue())).toList();
	}

	/**
	 * Lists the kinds a project has enabled, with their revision and any pending change.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @return the enabled kinds ordered by kind name
	 * @throws ApiException 404 {@code project_not_found} when the caller cannot see the project
	 */
	@Transactional(readOnly = true)
	public List<ActorKindResponse> listKinds(UUID userId, UUID projectId) {
		accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		return actorKindRepository.findAllOfProject(projectId).stream().map(this::toResponse).toList();
	}

	/**
	 * Reads the published rules of the requested kinds. Kinds the project has not enabled are left out of the result.
	 *
	 * @param projectId the project, which must come from the authenticated session, never the request
	 * @param kinds the kind names to read
	 * @return the published rules keyed by kind
	 */
	public Map<String, ActorRules> resolve(UUID projectId, Collection<String> kinds) {
		Map<String, ActorRules> rulesByKind = new HashMap<>();
		for (ActorKindRules row : actorKindRepository.findRulesOfKinds(projectId, kinds)) {
			rulesByKind.put(row.kind(), readRules(row.rules()));
		}
		return rulesByKind;
	}

	/**
	 * Reads the published rules of the kinds an ingest batch names and refuses the batch while its project is fenced. The
	 * fence and the rules come from one statement that runs outside a transaction, so a batch costs one round trip here.
	 *
	 * @param projectId the project, which must come from the authenticated key, never the request
	 * @param kinds the kind names the batch uses; may be empty, which still checks the fence
	 * @return the published rules keyed by kind, without the kinds the project has not enabled
	 * @throws ApiException 503 {@code project_maintenance} while a mutation holds the project's fence
	 */
	public Map<String, ActorRules> resolveForIngest(UUID projectId, Collection<String> kinds) {
		List<ActorKindRules> rows = actorKindRepository.findRulesOfKindsOrFenced(projectId, kinds.toArray(String[]::new));
		Map<String, ActorRules> rulesByKind = HashMap.newHashMap(rows.size());
		for (ActorKindRules row : rows) {
			if (row.fenced()) {
				throw ActorMaintenance.projectMaintenance();
			}
			rulesByKind.put(row.kind(), readRules(row.rules()));
		}
		return rulesByKind;
	}

	/**
	 * Parses the published rules of a kind row the caller already loaded, so a read that also pins the row's revision
	 * uses the same rules text.
	 *
	 * @param row the kind row
	 * @return the published rules
	 */
	public ActorRules publishedRules(ActorKindRow row) {
		return readRules(row.getRules());
	}

	/**
	 * Reads the rules an edit staged and that wait for their rebuild, so the rebuild replays under them.
	 *
	 * @param row the kind row
	 * @return the staged rules, or {@code null} when no edit waits
	 */
	public ActorRules stagedRules(ActorKindRow row) {
		return row.getPendingRules() == null ? null : readRules(row.getPendingRules());
	}

	/**
	 * Enables a kind, or stages a new revision of one that is enabled. An expected revision of 0 creates the kind; any
	 * other value must equal the kind's current revision and the kind must have no edit waiting.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param kind the kind name from the path, which the preset or rules must match
	 * @param request the expected revision with exactly one of a preset or complete rules
	 * @return the kind after the write
	 * @throws ApiException 400 {@code invalid_actor_kind} when the request or rules are invalid, 404
	 * {@code project_not_found}, 403 {@code forbidden} without the settings permission, 409 {@code version_conflict}
	 * when the revision is stale or an edit is already waiting, 409 {@code project_archived}
	 */
	@Transactional
	public ActorKindResponse putKind(UUID userId, UUID projectId, String kind, ActorKindRequest request) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		ProjectPack pack = packRegistry.require(access.project().getType());
		ActorRules requested = requestedRules(pack, kind, request);
		validate(requested, pack);
		long expectedRevision = request.expectedRevision();
		long newRevision;
		if (expectedRevision == 0) {
			newRevision = 1;
			createKind(projectId, kind, requested, pack);
		} else {
			newRevision = expectedRevision + 1;
			stageRevision(projectId, kind, expectedRevision, requested);
		}
		auditService.record(AuditEvent.of(AuditAction.PROJECT_ACTOR_KIND_CHANGED).actor(userId)
			.org(access.project().getOrgId()).project(projectId)
			.detail(AuditDetailKey.KIND, kind).detail(AuditDetailKey.REVISION, newRevision));
		return toResponse(findKind(projectId, kind));
	}

	/**
	 * Republishes a kind's current rules at a new revision, so its sessions rebuild through the scheduler. Used when game
	 * data the kind's sessions read changes, such as a server link. A kind with an edit already waiting needs nothing more:
	 * that edit publishes a new revision too.
	 *
	 * @param projectId the project
	 * @param kind the kind to republish; a kind the project has not enabled is left alone
	 */
	@Transactional
	public void republish(UUID projectId, String kind) {
		actorKindRepository.findOfProject(projectId, kind).ifPresent((row) ->
			actorKindRepository.stagePendingRules(projectId, kind, row.getRevision(), row.getRules()));
	}

	private void createKind(UUID projectId, String kind, ActorRules requested, ProjectPack pack) {
		pack.presets().values().stream().filter((preset) -> kind.equals(preset.kind())).findFirst()
			.ifPresent((preset) -> requireKeepsRequirements(preset, requested));
		if (actorKindRepository.insertIfAbsent(projectId, kind, writeRules(requested)) == 0) {
			throw versionConflict();
		}
		actorActivityNames.publish(projectId, kind, FIRST_REVISION, requested);
	}

	private void stageRevision(UUID projectId, String kind, long expectedRevision, ActorRules requested) {
		ActorKindRow current = actorKindRepository.findOfProject(projectId, kind)
			.orElseThrow(ActorKindService::versionConflict);
		requireKeepsRequirements(readRules(current.getRules()), requested);
		if (actorKindRepository.stagePendingRules(projectId, kind, expectedRevision, writeRules(requested)) == 0) {
			throw versionConflict();
		}
	}

	private ActorKindRow findKind(UUID projectId, String kind) {
		return actorKindRepository.findOfProject(projectId, kind).orElseThrow(ActorKindService::versionConflict);
	}

	private ActorRules requestedRules(ProjectPack pack, String kind, ActorKindRequest request) {
		boolean hasPreset = request.preset() != null;
		boolean hasRules = request.rules() != null && !request.rules().isNull();
		if (hasPreset == hasRules) {
			throw invalid("Send exactly one of preset or rules");
		}
		ActorRules rules;
		if (hasPreset) {
			rules = pack.presets().get(request.preset());
			if (rules == null) {
				throw invalid("Choose a preset this project type offers");
			}
		} else {
			rules = readRules(request.rules());
		}
		if (!kind.equals(rules.kind())) {
			throw invalid("The kind in the path must match the kind of the preset or rules");
		}
		return rules;
	}

	private static void validate(ActorRules rules, ProjectPack pack) {
		Map<String, EventDescriptor> eventsByName = pack.events().stream()
			.collect(Collectors.toMap(EventDescriptor::name, Function.identity()));
		try {
			ActorRulesValidator.validate(rules, eventsByName);
		} catch (IllegalArgumentException exception) {
			throw invalid(exception.getMessage());
		}
	}

	/**
	 * Refuses a rules object that changes what the kind needs from ingest, so a revision keeps the identity, partition,
	 * key kinds and required keys of the rules it replaces.
	 *
	 * @param baseline the rules the kind has now, or the preset it is created from
	 * @param requested the rules that would replace them
	 * @throws ApiException 400 {@code invalid_actor_kind} when an ingest requirement differs
	 */
	private static void requireKeepsRequirements(ActorRules baseline, ActorRules requested) {
		boolean sameRequirements = baseline.identity().equals(requested.identity())
			&& Objects.equals(baseline.partition(), requested.partition())
			&& baseline.keyKinds().equals(requested.keyKinds())
			&& baseline.required().equals(requested.required());
		if (!sameRequirements) {
			throw invalid("Identity, partition, key kinds and required keys cannot change for this kind");
		}
	}

	private ActorKindResponse toResponse(ActorKindRow row) {
		return ActorKindResponse.of(row, readRules(row.getRules()));
	}

	private ActorRules readRules(JsonNode rules) {
		try {
			return objectMapper.treeToValue(rules, ActorRules.class);
		} catch (JacksonException exception) {
			throw invalid("Rules do not match the actor rules format");
		}
	}

	private ActorRules readRules(String rulesJson) {
		try {
			return objectMapper.readValue(rulesJson, ActorRules.class);
		} catch (JacksonException exception) {
			throw new IllegalStateException("Stored actor rules cannot be read", exception);
		}
	}

	private String writeRules(ActorRules rules) {
		return objectMapper.writeValueAsString(rules);
	}

	private static ApiException invalid(String detail) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_actor_kind", detail);
	}

	private static ApiException versionConflict() {
		return new ApiException(HttpStatus.CONFLICT, "version_conflict",
			"This kind changed since you loaded it. Reload and try again");
	}
}
