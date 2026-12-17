package cc.fascinated.prism.analytics.actor.service.maintenance;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.session.SessionReader;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Finds the actors a publication must replay. An actor is dirty when it has a non-heartbeat receipt in the window, an
 * event that became due since the last watermark, or a session still open or pending at the published revision. A
 * heartbeat alone marks an actor dirty only through an open session, so an idle heartbeat costs no replay. Receipts are
 * read from the previous watermark less two flush windows, so a late asynchronous insert is picked up on the next pass.
 * A late insert older than that overlap is reached by a rotating pass over one span of older receipts per publication.
 */
@Component
public class ActorReceiptScanner {

	/**
	 * Slots the older-receipt pass rotates through. Each publication re-reads one slot of older receipts, so a late insert
	 * that missed the overlap is reached within this many publications.
	 */
	private static final int ROTATION_SLOTS = 24;
	private static final String RECEIPT_PREDICATE = "received_at >= fromUnixTimestamp64Milli({receivedFrom:Int64}) "
		+ "AND received_at < fromUnixTimestamp64Milli({receivedUntil:Int64}) "
		+ "AND timestamp >= fromUnixTimestamp64Milli({floor:Int64}) "
		+ "AND timestamp <= fromUnixTimestamp64Milli({horizon:Int64})";
	private static final String DUE_PREDICATE = "timestamp > fromUnixTimestamp64Milli({previousHorizon:Int64}) "
		+ "AND timestamp <= fromUnixTimestamp64Milli({horizon:Int64}) "
		+ "AND timestamp >= fromUnixTimestamp64Milli({floor:Int64}) "
		+ "AND received_at < fromUnixTimestamp64Milli({horizon:Int64})";
	private static final String ACTIVE_ACTOR_PAGE = "SELECT DISTINCT actor_id FROM events "
		+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND actor_id > {after:String} AND actor_id != '' AND NOT has({heartbeats:Array(String)}, event_name) AND %s "
		+ "ORDER BY actor_id LIMIT {pageSize:UInt64}";

	private final Client client;
	private final ActorBuildProperties properties;
	private final SessionReader sessionReader;

	/**
	 * Creates the scanner.
	 *
	 * @param client the default ClickHouse client
	 * @param properties the flush window the receipt overlap is derived from, and the page size
	 * @param sessionReader lists the actors with open sessions
	 */
	public ActorReceiptScanner(Client client, ActorBuildProperties properties, SessionReader sessionReader) {
		this.client = client;
		this.properties = properties;
		this.sessionReader = sessionReader;
	}

	/**
	 * The time frame one scan covers.
	 *
	 * @param publishAt the build time the publication freezes
	 * @param horizon the receipt watermark the publication advances to, exclusive
	 * @param previousHorizon the watermark the kind is at, or {@code null} before the first build
	 * @param retentionDays the project retention; events older than it are not replayed
	 */
	public record ScanWindow(Instant publishAt, Instant horizon, Instant previousHorizon, int retentionDays) {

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
			dirty.addAll(collectReceipts(projectId, actorKind, heartbeats, 0L, horizon, floor, horizon));
		} else {
			long previous = window.previousHorizon().toEpochMilli();
			long overlapStart = window.previousHorizon().minus(properties.flushWindow().multipliedBy(2)).toEpochMilli();
			dirty.addAll(collectReceipts(projectId, actorKind, heartbeats, overlapStart, horizon, floor, horizon));

			Map<String, Object> dueParameters = scanParameters(projectId, actorKind, heartbeats);
			dueParameters.put("previousHorizon", previous);
			dueParameters.put("horizon", horizon);
			dueParameters.put("floor", floor);
			dirty.addAll(collectActors(DUE_PREDICATE, dueParameters));

			long span = properties.maxHorizonSpan().toMillis();
			long slot = Math.floorMod(publishedRevision, ROTATION_SLOTS);
			long olderUntil = overlapStart - slot * span;
			dirty.addAll(collectReceipts(projectId, actorKind, heartbeats, olderUntil - span, olderUntil, floor,
				horizon));
		}
		dirty.addAll(sessionReader.openActorIds(projectId, actorKind, publishedRevision));
		return List.copyOf(dirty);
	}

	/**
	 * Lists the actors with a non-heartbeat receipt in one range of receipt times.
	 *
	 * @param projectId the project
	 * @param actorKind the actor kind
	 * @param heartbeats the heartbeat names, which do not count as activity
	 * @param receivedFrom the first receipt time, in epoch milliseconds (inclusive)
	 * @param receivedUntil the last receipt time, in epoch milliseconds (exclusive)
	 * @param floor the oldest event time still retained, in epoch milliseconds
	 * @param horizon the event-time horizon, in epoch milliseconds
	 * @return the matching actor IDs
	 */
	private List<String> collectReceipts(UUID projectId, String actorKind, List<String> heartbeats, long receivedFrom,
		long receivedUntil, long floor, long horizon) {
		Map<String, Object> parameters = scanParameters(projectId, actorKind, heartbeats);
		parameters.put("receivedFrom", receivedFrom);
		parameters.put("receivedUntil", receivedUntil);
		parameters.put("floor", floor);
		parameters.put("horizon", horizon);
		return collectActors(RECEIPT_PREDICATE, parameters);
	}

	private Map<String, Object> scanParameters(UUID projectId, String actorKind, List<String> heartbeats) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("actorKind", actorKind);
		parameters.put("heartbeats", heartbeats);
		return parameters;
	}

	/**
	 * Walks the matching actors in keyset pages, so a page is the only thing held at once.
	 *
	 * @param timePredicate the time filter, which names its parameters
	 * @param parameters the query parameters, without the paging cursor
	 * @return the actor IDs that matched
	 */
	private List<String> collectActors(String timePredicate, Map<String, Object> parameters) {
		String statement = ACTIVE_ACTOR_PAGE.formatted(timePredicate);
		List<String> actors = new ArrayList<>();
		String after = "";
		while (true) {
			Map<String, Object> pageParameters = new HashMap<>(parameters);
			pageParameters.put("after", after);
			pageParameters.put("pageSize", properties.receiptPageSize());
			List<GenericRecord> records = client.queryAll(statement, pageParameters);
			for (GenericRecord record : records) {
				actors.add(record.getString("actor_id"));
			}
			if (records.size() < properties.receiptPageSize()) {
				return actors;
			}
			after = actors.getLast();
		}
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
