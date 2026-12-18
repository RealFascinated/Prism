package cc.fascinated.prism.analytics.actor.service.maintenance;

import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Acquisition;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ProjectEventMaintenance;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import com.clickhouse.client.api.Client;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Installs the first-touch bindings of a project's kinds and fills {@code actor_first_touch} from the retained events.
 * The bindings are the acquisition dimensions' events crossed with the kind's acquisition keys: a dimension names its
 * event, or the pack's first-activity event when it names none. One row per pair at the kind's rules revision. A
 * project-type pack without a first-activity event installs none for dimensions that name none.
 * <p>
 * Writes run under the project's fence from {@link ActorMaintenance}, so ingest and publication wait for them. Every
 * write is merge-safe: a first touch is an {@code argMin} over the same events, so a repeated fill yields the same state.
 */
@Service
public class FirstTouchMaintenance {

	/**
	 * Fills one kind's revision from the retained events. It mirrors the select of {@code actor_first_touch_mv} (V58),
	 * so a backfilled state and a live one are built the same way, and it is limited to the project and kind.
	 */
	private static final String BACKFILL_KIND = "INSERT INTO actor_first_touch "
		+ "SELECT events.project_id, events.actor_kind, events.actor_id, bindings.dimension, bindings.revision, "
		+ "argMinState(tuple(JSONHas(toJSONString(events.properties), bindings.dimension), "
		+ "JSONExtractString(toJSONString(events.properties), bindings.dimension)), "
		+ "tuple(events.timestamp, events.received_at, hex(SHA256(toJSONString(events.properties))))), "
		+ "min(events.timestamp), max(events.retention_days) "
		+ "FROM events INNER JOIN (SELECT DISTINCT project_id, actor_kind, revision, event_name, dimension "
		+ "FROM actor_touch_bindings WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND revision = {revision:UInt64}) AS bindings "
		+ "ON events.project_id = bindings.project_id AND events.actor_kind = bindings.actor_kind "
		+ "AND events.event_name = bindings.event_name "
		+ "WHERE events.project_id = {projectId:UUID} AND events.actor_kind = {actorKind:String} "
		+ "AND events.actor_id != '' "
		+ "GROUP BY events.project_id, events.actor_kind, events.actor_id, bindings.dimension, bindings.revision";
	private static final String INSTALL_BINDINGS = "INSERT INTO actor_touch_bindings "
		+ "(project_id, actor_kind, revision, event_name, dimension) "
		+ "SELECT {projectId:UUID}, {actorKind:String}, {revision:UInt64}, tupleElement(pair, 1), tupleElement(pair, 2) "
		+ "FROM (SELECT arrayJoin(arrayZip({eventNames:Array(String)}, {dimensions:Array(String)})) AS pair)";

	private final ActorKindRepository actorKindRepository;
	private final ActorMaintenance actorMaintenance;
	private final ActorKindService actorKindService;
	private final ProjectEventMaintenance eventMaintenance;
	private final ProjectRepository projectRepository;
	private final PackRegistry packRegistry;
	private final Client client;

	/**
	 * Creates the service.
	 *
	 * @param actorKindRepository lists the kinds of a project and their rules revisions
	 * @param actorMaintenance fences the project around the writes
	 * @param actorKindService reads the published and staged rules of a kind
	 * @param eventMaintenance tells whether a retention change shrinks the stored events
	 * @param projectRepository reads the project's type, which selects its pack
	 * @param packRegistry resolves the pack that declares the first-activity event
	 * @param client the default ClickHouse client
	 */
	public FirstTouchMaintenance(ActorKindRepository actorKindRepository, ActorMaintenance actorMaintenance,
		ActorKindService actorKindService, ProjectEventMaintenance eventMaintenance,
		ProjectRepository projectRepository, PackRegistry packRegistry, Client client) {
		this.actorKindRepository = actorKindRepository;
		this.actorMaintenance = actorMaintenance;
		this.actorKindService = actorKindService;
		this.eventMaintenance = eventMaintenance;
		this.projectRepository = projectRepository;
		this.packRegistry = packRegistry;
		this.client = client;
	}

	/**
	 * Installs the first touches of each kind of a project: the bindings of every kind at its current rules revision, then the first touches filled from the retained
	 * events. The project is fenced for the whole install, so no event is written or published against a half-installed
	 * revision. A failure lifts the fence again when this install raised it, so the next build retries the kind instead of
	 * finding it fenced forever. Safe to repeat. The caller runs it only after the publisher reported that the kind needs it, never from a build that lost the publication lock.
	 *
	 * @param projectId the project
	 * @throws IllegalStateException when the project does not exist, so the caller's task is retried rather than skipped
	 */
	public void install(UUID projectId) {
		ProjectRow project = projectRepository.findById(projectId)
			.orElseThrow(() -> new IllegalStateException("Project " + projectId + " does not exist"));
		ProjectPack pack = packRegistry.require(project.getType());
		Optional<String> firstActivityEvent = pack.events().stream()
			.filter(ProjectPack.EventDescriptor::firstActivity)
			.map(ProjectPack.EventDescriptor::name)
			.findFirst();
		List<KindInstall> installs = new ArrayList<>();
		for (ActorKindRow kind : actorKindRepository.findAllOfProject(projectId)) {
			List<Binding> bindings = bindingsOf(currentRules(kind), firstActivityEvent);
			if (!bindings.isEmpty()) {
				installs.add(new KindInstall(kind.getKind(), kind.getRevision(), bindings));
			}
		}
		if (installs.isEmpty()) {
			return;
		}
		boolean raisesFence = !actorMaintenance.isFenced(projectId);
		actorMaintenance.fence(projectId);
		try {
			for (KindInstall install : installs) {
				installBindings(projectId, install);
				backfill(projectId, install.kind(), install.revision());
			}
		} catch (RuntimeException exception) {
			if (raisesFence) {
				actorMaintenance.unfence(projectId);
			}
			throw exception;
		}
		actorMaintenance.unfence(projectId);
	}

	/**
	 * Repairs the first touches after a retention change. A shrink removes winners that expired, and the next earliest
	 * retained event of those keys is the true first touch, so every kind is refilled from the retained events. An
	 * extension refills nothing: the history it would bring back was already removed, so a key with no winner keeps its
	 * gap rather than gaining a later event as its first touch. The shrink is detected from the stored event retention,
	 * so it must run before the retention is rewritten. Safe to repeat.
	 *
	 * @param projectId the project, fenced by the caller
	 * @param retentionDays the project's new retention in days
	 */
	public void reconcileRetention(UUID projectId, int retentionDays) {
		if (!eventMaintenance.hasRetentionAbove(projectId, retentionDays)) {
			return;
		}
		for (ActorKindRow kind : actorKindRepository.findAllOfProject(projectId)) {
			backfill(projectId, kind.getKind(), kind.getRevision());
		}
	}

	/**
	 * Picks the rules a kind's bindings are installed for: the staged rules while an edit waits, else the published ones.
	 *
	 * @param kind the kind
	 * @return the rules at the kind's current revision
	 */
	private ActorRules currentRules(ActorKindRow kind) {
		ActorRules staged = actorKindService.stagedRules(kind);
		return staged != null ? staged : actorKindService.publishedRules(kind);
	}

	/**
	 * Resolves the bindings a kind's rules declare, skipping dimensions with no event. Repeated installs add duplicate
	 * rows, which the backfill and the view read through {@code DISTINCT}, so they are harmless.
	 *
	 * @param rules the rules at the kind's current revision
	 * @param firstActivityEvent the pack's first-activity event, or empty when it declares none
	 * @return the event and dimension pair of each binding to install
	 */
	private static List<Binding> bindingsOf(ActorRules rules, Optional<String> firstActivityEvent) {
		if (rules.acquisition() == null || rules.acquisition().isEmpty()) {
			return List.of();
		}
		List<Binding> bindings = new ArrayList<>();
		for (Acquisition dimension : rules.acquisition()) {
			String eventName = dimension.event() != null ? dimension.event() : firstActivityEvent.orElse(null);
			if (eventName != null) {
				bindings.add(new Binding(eventName, dimension.key()));
			}
		}
		return bindings;
	}

	/**
	 * Inserts all bindings of one kind's revision in one statement.
	 *
	 * @param projectId the project
	 * @param install the kind, its rules revision and the bindings to write
	 */
	private void installBindings(UUID projectId, KindInstall install) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("actorKind", install.kind());
		parameters.put("revision", install.revision());
		parameters.put("eventNames", install.bindings().stream().map(Binding::eventName).toList());
		parameters.put("dimensions", install.bindings().stream().map(Binding::dimension).toList());
		client.execute(INSTALL_BINDINGS, parameters).join();
	}

	/**
	 * Fills the first touches of one kind's revision from the retained events.
	 *
	 * @param projectId the project
	 * @param kind the actor kind
	 * @param revision the rules revision
	 */
	private void backfill(UUID projectId, String kind, long revision) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("actorKind", kind);
		parameters.put("revision", revision);
		client.execute(BACKFILL_KIND, parameters).join();
	}

	private record Binding(String eventName, String dimension) {
	}

	private record KindInstall(String kind, long revision, List<Binding> bindings) {
	}
}
