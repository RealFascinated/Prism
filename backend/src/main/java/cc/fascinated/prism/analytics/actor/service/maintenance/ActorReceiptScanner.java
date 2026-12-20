package cc.fascinated.prism.analytics.actor.service.maintenance;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.repository.ActorOpenActorRepository;
import cc.fascinated.prism.analytics.actor.service.session.SessionReader;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Finds the actors a publication must replay. An actor is dirty when it has a non-heartbeat receipt in the window, an
 * event that became due since the last watermark, or a session still open or pending at the published revision. A
 * heartbeat alone marks an actor dirty only through an open session, so an idle heartbeat costs no replay. Normal runs
 * read the compact {@code actor_receipts} table, which is keyed by receipt time, so an idle scan touches no event rows;
 * only a first or staged run, which must read the full retained history, scans {@code events}. Receipts are read from
 * the previous watermark less two flush windows, so a late asynchronous insert is picked up on the next pass, and a
 * rotating pass over one span of older receipts per publication reaches a late insert that missed the overlap.
 */
@Component
public class ActorReceiptScanner {

	/**
	 * Slots the older-receipt pass rotates through. Each publication re-reads one slot of older receipts, so a late insert
	 * that missed the overlap is reached within this many publications.
	 */
	private static final int ROTATION_SLOTS = 24;

	/**
	 * Targets one change-check statement carries. Each target adds about a kilobyte of SQL, and ClickHouse rejects an
	 * HTTP form field over 128 KiB ({@code http_max_field_value_size}) with code 1000, so a statement stays far below it.
	 */
	private static final int CHANGE_TARGETS_PER_STATEMENT = 50;
	private static final String RECEIPT_PREDICATE = "max_received_at >= fromUnixTimestamp64Milli({receivedFrom:Int64}) "
		+ "AND min_received_at < fromUnixTimestamp64Milli({receivedUntil:Int64}) "
		+ "AND max_timestamp >= fromUnixTimestamp64Milli({floor:Int64}) "
		+ "AND min_timestamp <= fromUnixTimestamp64Milli({horizon:Int64})";
	private static final String EVENT_RECEIPT_PREDICATE = "received_at >= fromUnixTimestamp64Milli({receivedFrom:Int64}) "
		+ "AND received_at < fromUnixTimestamp64Milli({receivedUntil:Int64}) "
		+ "AND timestamp >= fromUnixTimestamp64Milli({floor:Int64}) "
		+ "AND timestamp <= fromUnixTimestamp64Milli({horizon:Int64})";
	private static final String DUE_PREDICATE = "max_timestamp > fromUnixTimestamp64Milli({previousHorizon:Int64}) "
		+ "AND min_timestamp <= fromUnixTimestamp64Milli({horizon:Int64}) "
		+ "AND max_timestamp >= fromUnixTimestamp64Milli({floor:Int64}) "
		+ "AND min_received_at < fromUnixTimestamp64Milli({horizon:Int64})";
	private static final String ACTIVE_ACTORS = "SELECT DISTINCT actor_id FROM actor_receipts "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND NOT has({heartbeats:Array(String)}, event_name) AND %s";
	private static final String EVENT_ACTIVE_ACTORS = "SELECT DISTINCT actor_id FROM events "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND actor_id != '' AND NOT has({heartbeats:Array(String)}, event_name) AND %s";

	private final Client client;
	private final ActorBuildProperties properties;
	private final SessionReader sessionReader;
	private final ActorOpenActorRepository openActorRepository;

	/**
	 * Creates the scanner.
	 *
	 * @param client the default ClickHouse client
	 * @param properties the flush window the receipt overlap is derived from
	 * @param sessionReader lists the actors with open sessions when a kind has not initialized its open actor set
	 * @param openActorRepository lists the tracked open actors of an initialized kind
	 */
	public ActorReceiptScanner(Client client, ActorBuildProperties properties, SessionReader sessionReader,
		ActorOpenActorRepository openActorRepository) {
		this.client = client;
		this.properties = properties;
		this.sessionReader = sessionReader;
		this.openActorRepository = openActorRepository;
	}

	/**
	 * The time frame one scan covers.
	 *
	 * @param publishAt the build time the publication freezes
	 * @param horizon the receipt watermark the publication advances to, exclusive
	 * @param previousHorizon the watermark the kind is at, or {@code null} before the first build
	 * @param retentionDays the project retention; events older than it are not replayed
	 * @param openActorsInitialized whether the kind already tracks its open actors in Postgres
	 */
	public record ScanWindow(Instant publishAt, Instant horizon, Instant previousHorizon, int retentionDays,
		boolean openActorsInitialized) {

		/**
		 * Builds a window for a kind whose open actor tracking is not initialized, which reads the stored session
		 * versions for open actors.
		 *
		 * @param publishAt the build time the publication freezes
		 * @param horizon the receipt watermark the publication advances to, exclusive
		 * @param previousHorizon the watermark the kind is at, or {@code null} before the first build
		 * @param retentionDays the project retention; events older than it are not replayed
		 */
		public ScanWindow(Instant publishAt, Instant horizon, Instant previousHorizon, int retentionDays) {
			this(publishAt, horizon, previousHorizon, retentionDays, false);
		}

		public ScanWindow {
			Objects.requireNonNull(publishAt, "publishAt");
			Objects.requireNonNull(horizon, "horizon");
			if (!horizon.isBefore(publishAt)) {
				throw new IllegalArgumentException("the receipt watermark must trail the build time");
			}
			if (previousHorizon != null && previousHorizon.isAfter(horizon)) {
				throw new IllegalArgumentException("the receipt watermark must not move backwards");
			}
		}
	}

	/**
	 * One candidate kind the batch idle precheck tests for new receipts.
	 *
	 * @param key the candidate's {@code projectId:kind} key
	 * @param projectId the project
	 * @param actorKind the actor kind
	 * @param previousHorizon the kind's current receipt watermark
	 * @param horizon the watermark the publication would advance to
	 * @param floor the oldest retained event time
	 */
	public record ChangeTarget(String key, UUID projectId, String actorKind, Instant previousHorizon, Instant horizon,
		Instant floor) {
	}

	/**
	 * Computes the receipt watermark a publication at {@code publishAt} advances a kind to, applying the flush allowance,
	 * safety margin and one-span cap from the previous watermark.
	 *
	 * @param publishAt the build time the publication freezes
	 * @param previousHorizon the watermark the kind is at, or {@code null} before the first build
	 * @return the target watermark
	 */
	public Instant horizonFor(Instant publishAt, Instant previousHorizon) {
		Instant target = publishAt.minus(properties.asyncFlushAllowance()).minus(properties.safetyMargin())
			.truncatedTo(ChronoUnit.MILLIS);
		return cappedHorizon(target, previousHorizon);
	}

	/**
	 * Caps the watermark one publication advances to, so a backlog is published over several passes. The cap is measured
	 * from the previous watermark, which every pass moves forward only over receipts it has scanned.
	 *
	 * @param target the watermark the flush allowance and safety margin allow
	 * @param previousHorizon the watermark the kind is at, or {@code null} before the first build (no cap applies)
	 * @return the watermark to publish to, at most one span past the previous one
	 */
	public Instant cappedHorizon(Instant target, Instant previousHorizon) {
		if (previousHorizon == null) {
			return target;
		}
		Instant limit = previousHorizon.plus(properties.maxHorizonSpan());
		return target.isAfter(limit) ? limit : target;
	}

	/**
	 * Finds which candidate kinds have a receipt or due event in the window their next publication would scan, in one
	 * ClickHouse query. A false answer is only returned when no receipt can mark an actor dirty; heartbeats are not
	 * filtered out here because the caller only uses the result to skip a publication that would find no work.
	 *
	 * @param targets the candidate kinds not already known to need a publication
	 * @return the keys of the targets with a pending receipt or due event
	 */
	public Set<String> kindsWithReceiptChanges(List<ChangeTarget> targets) {
		Set<String> changed = new HashSet<>();
		for (int from = 0; from < targets.size(); from += CHANGE_TARGETS_PER_STATEMENT) {
			changed.addAll(changedTargetKeys(
				targets.subList(from, Math.min(targets.size(), from + CHANGE_TARGETS_PER_STATEMENT))));
		}
		return changed;
	}

	private Set<String> changedTargetKeys(List<ChangeTarget> targets) {
		StringBuilder sql = new StringBuilder();
		Map<String, Object> parameters = new HashMap<>();
		for (int index = 0; index < targets.size(); index++) {
			if (index > 0) {
				sql.append(" UNION ALL ");
			}
			ChangeTarget target = targets.get(index);
			Instant overlapStart = target.previousHorizon().minus(properties.flushWindow().multipliedBy(2));
			sql.append("(SELECT {key").append(index).append(":String} AS target_key FROM actor_receipts WHERE ")
				.append("project_id = {project").append(index).append(":UUID} AND actor_kind = {kind")
				.append(index).append(":String} AND (")
				.append("(max_received_at >= fromUnixTimestamp64Milli({overlap").append(index)
				.append(":Int64}) AND min_received_at < fromUnixTimestamp64Milli({horizon").append(index)
				.append(":Int64}) AND max_timestamp >= fromUnixTimestamp64Milli({floor").append(index)
				.append(":Int64}) AND min_timestamp <= fromUnixTimestamp64Milli({horizon").append(index)
				.append(":Int64})) OR (max_timestamp > fromUnixTimestamp64Milli({previous").append(index)
				.append(":Int64}) AND min_timestamp <= fromUnixTimestamp64Milli({horizon").append(index)
				.append(":Int64}) AND max_timestamp >= fromUnixTimestamp64Milli({floor").append(index)
				.append(":Int64}) AND min_received_at < fromUnixTimestamp64Milli({horizon").append(index)
				.append(":Int64}))) LIMIT 1)");
			parameters.put("key" + index, target.key());
			parameters.put("project" + index, target.projectId().toString());
			parameters.put("kind" + index, target.actorKind());
			parameters.put("overlap" + index, overlapStart.toEpochMilli());
			parameters.put("previous" + index, target.previousHorizon().toEpochMilli());
			parameters.put("horizon" + index, target.horizon().toEpochMilli());
			parameters.put("floor" + index, target.floor().toEpochMilli());
		}
		Set<String> changed = new HashSet<>();
		for (GenericRecord record : client.queryAll(sql.toString(), parameters,
			ClickHouseQuerySettings.withoutStatistics())) {
			changed.add(record.getString("target_key"));
		}
		return changed;
	}

	/**
	 * Lists the actors a publication must replay, in actor order. A first run, or a run that replays under staged rules,
	 * carries no previous watermark and therefore reads every retained receipt up to the horizon.
	 *
	 * @param projectId the project, from the build job
	 * @param actorKind the actor kind
	 * @param rules the kind's rules, which name the heartbeat events
	 * @param publishedRevision the revision readers pin, which decides the open sessions and the rotating slot
	 * @param window the frozen time frame of the scan
	 * @return the dirty actor IDs, sorted and without duplicates
	 */
	public List<String> scan(UUID projectId, String actorKind, ActorRules rules, long publishedRevision,
		ScanWindow window) {
		List<String> heartbeats = heartbeatNames(rules);
		long floor = window.publishAt().minus(Duration.ofDays(window.retentionDays())).toEpochMilli();
		long horizon = window.horizon().toEpochMilli();
		TreeSet<String> dirty = new TreeSet<>();

		if (window.previousHorizon() == null) {
			dirty.addAll(collectActors(EVENT_ACTIVE_ACTORS, EVENT_RECEIPT_PREDICATE, projectId, actorKind,
				heartbeats, 0L, horizon, floor, horizon, null));
		} else {
			long previous = window.previousHorizon().toEpochMilli();
			long overlapStart = window.previousHorizon().minus(properties.flushWindow().multipliedBy(2)).toEpochMilli();
			dirty.addAll(collectActors(ACTIVE_ACTORS, RECEIPT_PREDICATE, projectId, actorKind, heartbeats, overlapStart,
				horizon, floor, horizon, null));

			Map<String, Object> dueParameters = scanParameters(projectId, actorKind, heartbeats);
			dueParameters.put("previousHorizon", previous);
			dueParameters.put("horizon", horizon);
			dueParameters.put("floor", floor);
			dirty.addAll(collectActors(ACTIVE_ACTORS, DUE_PREDICATE, projectId, actorKind, heartbeats, 0, 0, floor,
				horizon, dueParameters));

			long span = properties.maxHorizonSpan().toMillis();
			long slot = Math.floorMod(publishedRevision, ROTATION_SLOTS);
			long olderUntil = overlapStart - slot * span;
			dirty.addAll(collectActors(ACTIVE_ACTORS, RECEIPT_PREDICATE, projectId, actorKind, heartbeats,
				olderUntil - span, olderUntil, floor, horizon, null));
		}
		dirty.addAll(window.openActorsInitialized()
			? openActorRepository.findOpenActorIds(projectId, actorKind)
			: sessionReader.openActorIds(projectId, actorKind, publishedRevision));
		return List.copyOf(dirty);
	}

	/**
	 * Lists the distinct actors that match one receipt query in a single read. The time filters are not a prefix of the
	 * events sort key, so every keyset page would re-read the whole window; one read touches each row once, and the
	 * caller sorts and deduplicates the result.
	 *
	 * @param query the query template naming the table and selecting {@code actor_id}
	 * @param timePredicate the time filter, which names its parameters
	 * @param projectId the project
	 * @param actorKind the actor kind
	 * @param heartbeats the heartbeat event names to ignore
	 * @param receivedFrom the first receipt time, in epoch milliseconds (inclusive)
	 * @param receivedUntil the last receipt time, in epoch milliseconds (exclusive)
	 * @param floor the oldest event time still retained, in epoch milliseconds
	 * @param horizon the event-time horizon, in epoch milliseconds
	 * @param explicitParameters prebuilt query parameters when the predicate does not use the receipt range, or
	 *                           {@code null} to build them from the receipt and horizon arguments
	 * @return the matching actor IDs
	 */
	private List<String> collectActors(String query, String timePredicate, UUID projectId, String actorKind,
		List<String> heartbeats, long receivedFrom, long receivedUntil, long floor, long horizon,
		Map<String, Object> explicitParameters) {
		Map<String, Object> parameters = explicitParameters != null ? explicitParameters
			: scanParameters(projectId, actorKind, heartbeats);
		if (explicitParameters == null) {
			parameters.put("receivedFrom", receivedFrom);
			parameters.put("receivedUntil", receivedUntil);
			parameters.put("floor", floor);
			parameters.put("horizon", horizon);
		}
		List<GenericRecord> records = client.queryAll(query.formatted(timePredicate), parameters,
			ClickHouseQuerySettings.withoutStatistics());
		List<String> actors = new ArrayList<>(records.size());
		for (GenericRecord record : records) {
			actors.add(record.getString("actor_id"));
		}
		return actors;
	}

	private Map<String, Object> scanParameters(UUID projectId, String actorKind, List<String> heartbeats) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("actorKind", actorKind);
		parameters.put("heartbeats", heartbeats);
		return parameters;
	}

	/**
	 * Lists the event names that only keep a session alive, which a scan must not count as activity.
	 *
	 * @param rules the kind's rules
	 * @return the heartbeat names of every lifecycle stream, empty for other modes
	 */
	static List<String> heartbeatNames(ActorRules rules) {
		if (rules.streams() == null) {
			return List.of();
		}
		return rules.streams().stream().map(ActorRules.Stream::heartbeat).filter(Objects::nonNull).distinct().toList();
	}
}
