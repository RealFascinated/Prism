package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.dto.ActorKindResponse;
import cc.fascinated.prism.analytics.actor.model.ActorBackfillTarget;
import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorKindRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorMaintenance;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

/**
 * Enables actor kinds for a project and reads their rules. A project starts with the kinds its type enables by default:
 * the generic kind every project has, then the presets its type lists. Republishing stages the current rules for a new
 * revision so the kind's sessions rebuild, and pending rules wait for their rebuild while the published rules stay in
 * force.
 */
@Service
public class ActorKindService {

	/** The preset every project has enabled from creation, see {@link #ensureGeneric}. */
	public static final String GENERIC_PRESET_ID = "generic";

	private final ActorKindRepository actorKindRepository;
	private final AccessService accessService;
	private final PackRegistry packRegistry;
	private final ObjectMapper objectMapper;

	/**
	 * Builds the service. Rules are read with a mapper that rejects unknown fields, so a misspelled key fails instead of
	 * being dropped.
	 *
	 * @param actorKindRepository reads and writes the enabled kinds
	 * @param accessService decides who may view the project
	 * @param packRegistry the project types and their presets
	 * @param objectMapper the application mapper, rebuilt with strict reading
	 */
	public ActorKindService(ActorKindRepository actorKindRepository, AccessService accessService,
		PackRegistry packRegistry, ObjectMapper objectMapper) {
		this.actorKindRepository = actorKindRepository;
		this.accessService = accessService;
		this.packRegistry = packRegistry;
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
		actorKindRepository.insertIfAbsent(projectId, preset.kind(), writeRules(preset));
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
	 * @return the error for an actor kind the project does not enable
	 */
	public static ApiException unknownActorKind() {
		return new ApiException(HttpStatus.BAD_REQUEST, "unknown_actor_kind", "actor_kind is not enabled for this project");
	}

	/**
	 * Reads the published rules of one kind, which the project must enable.
	 *
	 * @param projectId the project, which must come from the authenticated session, never the request
	 * @param kind the kind name to read
	 * @return the published rules of the kind
	 * @throws ApiException 400 {@code unknown_actor_kind} when the project does not enable the kind
	 */
	public ActorRules require(UUID projectId, String kind) {
		ActorRules rules = resolve(projectId, List.of(kind)).get(kind);
		if (rules == null) {
			throw unknownActorKind();
		}
		return rules;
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

	private ActorKindResponse toResponse(ActorKindRow row) {
		return ActorKindResponse.of(row, readRules(row.getRules()));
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
}
