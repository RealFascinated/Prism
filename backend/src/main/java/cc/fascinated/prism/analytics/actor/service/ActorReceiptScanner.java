package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.config.ActorBuildProperties;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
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
 */
@Component
public class ActorReceiptScanner {

	private static final String RECEIPT_PREDICATE = "received_at >= fromUnixTimestamp64Milli({receivedFrom:Int64}) "
		+ "AND received_at < fromUnixTimestamp64Milli({horizon:Int64}) "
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
	 * Lists the actors a publication must replay, in actor order.
	 *
	 * @param projectId the project, from the build job
	 * @param actorKind the actor kind
	 * @param rules the kind's rules, which name the heartbeat events
	 * @param publishedRevision the revision readers pin, which decides the open sessions
	 * @param window the frozen time frame of the scan
	 * @return the dirty actor IDs, sorted and without duplicates
	 */
	public List<String> scan(UUID projectId, String actorKind, ActorRules rules, long publishedRevision,
		ScanWindow window) {
		List<String> heartbeats = heartbeatNames(rules);
		long floor = window.publishAt().minus(Duration.ofDays(window.retentionDays())).toEpochMilli();
		long horizon = window.horizon().toEpochMilli();
		long receivedFrom = window.previousHorizon() == null ? 0L
			: window.previousHorizon().minus(properties.flushWindow().multipliedBy(2)).toEpochMilli();

		TreeSet<String> dirty = new TreeSet<>();
		Map<String, Object> receiptParameters = scanParameters(projectId, actorKind, heartbeats);
		receiptParameters.put("receivedFrom", receivedFrom);
		receiptParameters.put("horizon", horizon);
		receiptParameters.put("floor", floor);
		dirty.addAll(collectActors(RECEIPT_PREDICATE, receiptParameters));

		if (window.previousHorizon() != null) {
			Map<String, Object> dueParameters = scanParameters(projectId, actorKind, heartbeats);
			dueParameters.put("previousHorizon", window.previousHorizon().toEpochMilli());
			dueParameters.put("horizon", horizon);
			dueParameters.put("floor", floor);
			dirty.addAll(collectActors(DUE_PREDICATE, dueParameters));
		}
		dirty.addAll(sessionReader.openActorIds(projectId, actorKind, publishedRevision));
		return List.copyOf(dirty);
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
