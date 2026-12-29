package cc.fascinated.prism.analytics.actor.service.maintenance;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.model.ActorKindRow;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Acquisition;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.repository.ActorKindRepository;
import cc.fascinated.prism.analytics.clickhouse.maintenance.ProjectEventMaintenance;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupLog;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import com.clickhouse.client.api.Client;
import java.time.Duration;
import java.util.ArrayList;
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
 * Ingest keeps running during an install: every write is merge-safe, because a first touch is an {@code argMin} over the
 * same events, so an event that both the view and the fill read yields the same state.
 */
@Service
public class FirstTouchMaintenance {

	private static final String OF_KIND = "events.project_id = {projectId:UUID} AND events.actor_kind = {actorKind:String} "
		+ "AND events.actor_id != '' AND events.event_name IN (SELECT event_name FROM actor_touch_bindings "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND revision = {revision:UInt64})";
	/**
	 * Fills one kind's revision from the retained events. It mirrors the select of {@code actor_first_touch_mv} (V58),
	 * so a backfilled state and a live one are built the same way, and it is limited to the project and kind. The earliest
	 * events of each actor are found first, because only their properties are then read and hashed.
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
		+ "PREWHERE " + OF_KIND + " AND (events.actor_id, events.event_name, events.timestamp, events.received_at) IN ("
		+ "SELECT actor_id, event_name, tupleElement(earliest, 1), tupleElement(earliest, 2) FROM ("
		+ "SELECT actor_id, event_name, min(tuple(timestamp, received_at)) AS earliest FROM events WHERE " + OF_KIND
		+ " GROUP BY actor_id, event_name)) "
		+ "GROUP BY events.project_id, events.actor_kind, events.actor_id, bindings.dimension, bindings.revision";
	private static final String INSTALL_BINDINGS = "INSERT INTO actor_touch_bindings "
		+ "(project_id, actor_kind, revision, event_name, dimension) "
		+ "SELECT {projectId:UUID}, {actorKind:String}, {revision:UInt64}, tupleElement(pair, 1), tupleElement(pair, 2) "
		+ "FROM (SELECT arrayJoin(arrayZip({eventNames:Array(String)}, {dimensions:Array(String)})) AS pair)";

	private static final Duration GROUP_CHECK_INTERVAL = Duration.ofMillis(100);

	private final ActorKindRepository actorKindRepository;
	private final IngestGroupLog ingestGroupLog;
	private final ProjectEventMaintenance eventMaintenance;
	private final Client client;
	private final ActorBuildProperties properties;

	/**
	 * Creates the service.
	 *
	 * @param actorKindRepository lists the kinds of a project and their rules revisions
	 * @param ingestGroupLog tells when the writes in flight are stored
	 * @param eventMaintenance tells whether a retention change shrinks the stored events
	 * @param client the default ClickHouse client
	 * @param properties limits the statement that fills the first touches
	 */
	public FirstTouchMaintenance(ActorKindRepository actorKindRepository, IngestGroupLog ingestGroupLog,
		ProjectEventMaintenance eventMaintenance, Client client, ActorBuildProperties properties) {
		this.actorKindRepository = actorKindRepository;
		this.ingestGroupLog = ingestGroupLog;
		this.eventMaintenance = eventMaintenance;
		this.client = client;
		this.properties = properties;
	}

	/**
	 * Installs the first touches of one kind at a revision of its rules: the bindings, then the first touches filled from
	 * the retained events. The bindings go in first, so {@code actor_first_touch_mv} covers every event written from then
	 * on; the fill waits for the writes already in flight, which the view may have missed, to be stored. Safe to repeat.
	 *
	 * @param projectId the project
	 * @param kind the kind
	 * @param pack the project's pack
	 * @param rules the rules to install
	 * @param revision the revision of those rules
	 */
	public void install(UUID projectId, String kind, ProjectPack pack, ActorRules rules, long revision) {
		List<Binding> bindings = bindingsOf(rules, pack.events().stream()
			.filter(ProjectPack.EventDescriptor::firstActivity).map(ProjectPack.EventDescriptor::name).findFirst());
		if (bindings.isEmpty()) {
			return;
		}
		installBindings(projectId, new KindInstall(kind, revision, bindings));
		awaitGroups(ingestGroupLog.lastGroup());
		backfill(projectId, kind, revision);
	}

	private void awaitGroups(long group) {
		while (ingestGroupLog.frontier().group() < group) {
			try {
				Thread.sleep(GROUP_CHECK_INTERVAL);
			} catch (InterruptedException exception) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException("Interrupted while waiting for ingest to store its groups", exception);
			}
		}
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
	 * Lists the events that set a dimension. A dimension that names no event is set by the kind's first activity event.
	 *
	 * @param rules the kind's rules
	 * @param firstActivityEvent the event the pack counts as an actor's first activity, if it has one
	 * @return the bindings, none for a kind without acquisition dimensions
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
		client.execute(INSTALL_BINDINGS, Map.of("projectId", projectId.toString(), "actorKind", install.kind(),
			"revision", install.revision(),
			"eventNames", install.bindings().stream().map(Binding::eventName).toList(),
			"dimensions", install.bindings().stream().map(Binding::dimension).toList())).join();
	}

	/**
	 * Fills the first touches of one kind's revision from the retained events.
	 *
	 * @param projectId the project
	 * @param kind the actor kind
	 * @param revision the rules revision
	 */
	private void backfill(UUID projectId, String kind, long revision) {
		client.execute(BACKFILL_KIND, Map.of("projectId", projectId.toString(), "actorKind", kind,
			"revision", revision), properties.statementSettings()).join();
	}

	private record Binding(String eventName, String dimension) {
	}

	private record KindInstall(String kind, long revision, List<Binding> bindings) {
	}
}
