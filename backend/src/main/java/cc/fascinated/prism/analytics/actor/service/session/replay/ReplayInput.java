package cc.fascinated.prism.analytics.actor.service.session.replay;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.service.session.replay.ReplayEvent.Role;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import cc.fascinated.prism.analytics.ingest.validation.actor.ActorContextValidator;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Streams the retained events of a batch of actors into the replays of their kind, in replay order, one page at a time.
 * Events are read in ClickHouse's order of {@code (actor_id, timestamp)}, so one page holds a run of actors and each
 * actor's events arrive in time order across pages. A page never ends inside a group of equal timestamps of one actor:
 * that group is re-read whole in the next page, so ties are ordered by {@link ReplayEvent#ORDER} across page boundaries
 * and no event is fed twice. Paging compares actor IDs only inside ClickHouse, so it follows ClickHouse's byte order.
 */
@Component
public class ReplayInput {

	/**
	 * Rows per page when a batch's events are read. Every page scans the batch's remaining events again, so a small page
	 * makes a long history slow, while a page is held in memory whole, so it cannot grow without limit.
	 */
	static final int PAGE_SIZE_LIMIT = 50_000;

	private static final String PAGE_QUERY_HEAD = "SELECT actor_id, toUnixTimestamp64Milli(timestamp) AS at_ms, "
		+ "toUnixTimestamp64Milli(received_at) AS received_ms, event_name, ";

	/**
	 * The page query after its property expression. The cursor is exclusive: the page starts at the first event after
	 * {@code (cursorActorId, cursorAt)}, and the start cursor sits one millisecond before the floor, so every actor's page
	 * starts at the floor.
	 */
	private static final String PAGE_QUERY_TAIL = " AS properties_json "
		+ "FROM events WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND actor_id IN {actorIds:Array(String)} "
		+ "AND (actor_id > {cursorActorId:String} "
		+ "OR (actor_id = {cursorActorId:String} AND timestamp > fromUnixTimestamp64Milli({cursorAt:Int64}))) "
		+ "AND timestamp >= fromUnixTimestamp64Milli({floor:Int64}) "
		+ "AND timestamp < fromUnixTimestamp64Milli({until:Int64}) "
		+ "AND received_at < fromUnixTimestamp64Milli({horizon:Int64}) "
		+ "AND (empty({names:Array(String)}) OR has({names:Array(String)}, event_name)) "
		+ "ORDER BY actor_id, timestamp LIMIT {limit:UInt64}";

	private final Client client;
	private final ObjectMapper objectMapper;
	private final int pageRows;

	/**
	 * Creates the input with the production page size.
	 *
	 * @param client the default ClickHouse client
	 * @param objectMapper decodes the event properties
	 */
	@Autowired
	public ReplayInput(Client client, ObjectMapper objectMapper) {
		this(client, objectMapper, PAGE_SIZE_LIMIT);
	}

	/**
	 * Creates the input with an explicit page size, so tests can cut pages inside actors, groups and between them.
	 *
	 * @param client the default ClickHouse client
	 * @param objectMapper decodes the event properties
	 * @param pageRows the most rows one page reads, at least one
	 */
	ReplayInput(Client client, ObjectMapper objectMapper, int pageRows) {
		this.client = client;
		this.objectMapper = objectMapper;
		this.pageRows = pageRows;
	}

	/**
	 * Replays every retained event of each actor of a batch under the kind's rules, and returns each actor's replay
	 * results in the order the rules declare their streams. An actor with no events still gets its results, and a kind
	 * with no mode gives every actor an empty list.
	 *
	 * @param projectId the project the actors belong to
	 * @param actorKind the actor kind
	 * @param actorIds the actors, each listed once
	 * @param rules the rules to replay under
	 * @param floor the oldest event time that is still retained, in epoch milliseconds
	 * @param horizon the receipt watermark and event-time horizon, in epoch milliseconds; only events at or before it are
	 *                replayed
	 * @return the replay results of every actor, keyed by actor ID
	 */
	public Map<String, List<SessionReplay.Result>> replayActors(UUID projectId, String actorKind, List<String> actorIds,
		ActorRules rules, long floor, long horizon) {
		Map<String, List<SessionReplay.Result>> resultsByActor = HashMap.newHashMap(actorIds.size());
		List<Lane> templateLanes = lanes(rules);
		if (templateLanes.isEmpty()) {
			for (String actorId : actorIds) {
				resultsByActor.put(actorId, List.of());
			}
			return resultsByActor;
		}
		List<String> filter = queriedNames(templateLanes);
		String pageQuery = pageQuery(templateLanes);
		Map<String, List<Lane>> lanesByActor = HashMap.newHashMap(actorIds.size());
		for (String actorId : actorIds) {
			lanesByActor.put(actorId, lanes(rules));
		}

		Cursor cursor = new Cursor("", floor - 1);
		while (true) {
			List<Row> page = readPage(pageQuery, projectId, actorKind, actorIds, filter, cursor, horizon + 1, floor,
				horizon, pageRows);
			if (page.size() < pageRows) {
				feed(lanesByActor, page);
				break;
			}
			Row tail = page.getLast();
			int completeCount = page.size();
			while (completeCount > 0 && page.get(completeCount - 1).sameGroup(tail)) {
				completeCount--;
			}
			if (completeCount == 0) {
				List<Row> wholeGroup = readPage(pageQuery, projectId, actorKind, List.of(tail.actorId()), filter,
					new Cursor(tail.actorId(), tail.at() - 1), tail.at() + 1, floor, horizon, Long.MAX_VALUE);
				feed(lanesByActor, wholeGroup);
				cursor = new Cursor(tail.actorId(), tail.at());
				continue;
			}
			List<Row> complete = page.subList(0, completeCount);
			feed(lanesByActor, complete);
			Row last = complete.getLast();
			cursor = new Cursor(last.actorId(), last.at());
		}
		for (Map.Entry<String, List<Lane>> entry : lanesByActor.entrySet()) {
			resultsByActor.put(entry.getKey(), entry.getValue().stream().map((lane) -> lane.replay().finish(horizon))
				.toList());
		}
		return resultsByActor;
	}

	/**
	 * Lists the names the page query filters on. An empty list reads every event, which is needed when any lane takes
	 * every event.
	 *
	 * @param lanes the replays
	 * @return the names to read, or an empty list for every event
	 */
	private static List<String> queriedNames(List<Lane> lanes) {
		Set<String> names = new HashSet<>();
		for (Lane lane : lanes) {
			if (lane.takesEveryEvent()) {
				return List.of();
			}
			names.addAll(lane.names());
		}
		return List.copyOf(names);
	}

	/**
	 * Builds the page query for the keys the lanes read. The query reads no property the replay never looks at, so the
	 * cost of an event grows with the keys in use, not with the size of its payload.
	 *
	 * @param lanes the replays
	 * @return the page query
	 */
	private static String pageQuery(List<Lane> lanes) {
		Set<String> keys = new TreeSet<>();
		for (Lane lane : lanes) {
			keys.addAll(lane.propertyKeys());
		}
		return PAGE_QUERY_HEAD + propertiesJson(keys) + PAGE_QUERY_TAIL;
	}

	/**
	 * Builds the SQL for a JSON object holding only the given properties. Each key is read as its own subcolumn, so
	 * other properties are never read from storage. A key that is absent or JSON null is left out of the object, as it
	 * is in the full properties. A sub-object is read through the {@code ^} accessor, because a plain subcolumn read
	 * returns NULL for it; {@code ^} returns an empty object for an absent key, which is mapped back to NULL.
	 *
	 * @param keys the property keys, each a validated property key
	 * @return the SQL expression for the object's text, {@code '{}'} when there are no keys
	 */
	private static String propertiesJson(Set<String> keys) {
		if (keys.isEmpty()) {
			return "'{}'";
		}
		String pairs = keys.stream().map((key) -> {
			String quotedKey = ClickHouseSql.quoteIdentifier(key);
			return "concat(toJSONString(" + ClickHouseSql.literal(key) + "), ':', "
				+ "coalesce(toJSONString(properties." + quotedKey + "), "
				+ "nullIf(toJSONString(properties.^" + quotedKey + "), '{}')))";
		}).collect(Collectors.joining(", "));
		return "concat('{', arrayStringConcat([" + pairs + "], ','), '}')";
	}

	/**
	 * Reads one page of events of the actors after a cursor, in {@code (actor_id, timestamp)} order.
	 *
	 * @param pageQuery the page query for the keys the lanes read
	 * @param projectId the project the actors belong to
	 * @param actorKind the actor kind
	 * @param actorIds the actors to read
	 * @param names the event names to read, or an empty list for every event
	 * @param cursor the exclusive position the page starts after
	 * @param until the exclusive upper bound of event time, in epoch milliseconds
	 * @param floor the oldest event time that is still retained, in epoch milliseconds
	 * @param horizon the receipt watermark, in epoch milliseconds
	 * @param limit the most rows to return
	 * @return the rows of the page
	 */
	private List<Row> readPage(String pageQuery, UUID projectId, String actorKind, List<String> actorIds,
		List<String> names, Cursor cursor, long until, long floor, long horizon, long limit) {
		List<Row> rows = new ArrayList<>();
		for (GenericRecord record : client.queryAll(pageQuery, Map.of("projectId", projectId.toString(),
			"actorKind", actorKind, "actorIds", actorIds, "cursorActorId", cursor.actorId(), "cursorAt", cursor.at(),
			"names", names, "until", until, "floor", floor, "horizon", horizon, "limit", limit),
			ClickHouseQuerySettings.withoutStatistics())) {
			rows.add(new Row(record.getString("actor_id"), record.getLong("at_ms"), record.getLong("received_ms"),
				record.getString("event_name"),
				ReplayEvent.canonicalProperties(decodeProperties(record.getString("properties_json")))));
		}
		return rows;
	}

	/**
	 * Feeds complete timestamp groups to the lanes of each actor in the rows, each lane in replay order. Rows of one actor
	 * keep their time order, and actors do not share lanes. Every actor of the batch is fed, even with no rows in this page,
	 * so each replay sees the same sequence of feeds however the pages fall.
	 *
	 * @param lanesByActor the replays of every actor of the batch
	 * @param rows the rows, in {@code (actor_id, timestamp)} order
	 */
	private static void feed(Map<String, List<Lane>> lanesByActor, List<Row> rows) {
		Map<String, List<Row>> rowsByActor = new HashMap<>();
		for (Row row : rows) {
			rowsByActor.computeIfAbsent(row.actorId(), (actorId) -> new ArrayList<>()).add(row);
		}
		for (Map.Entry<String, List<Lane>> entry : lanesByActor.entrySet()) {
			feedActor(entry.getValue(), rowsByActor.getOrDefault(entry.getKey(), List.of()));
		}
	}

	/**
	 * Feeds one actor's rows to each of its lanes, in replay order.
	 *
	 * @param lanes the replays of the actor
	 * @param rows the actor's rows, in time order
	 */
	private static void feedActor(List<Lane> lanes, List<Row> rows) {
		for (Lane lane : lanes) {
			List<ReplayEvent> events = new ArrayList<>();
			for (Row row : rows) {
				if (lane.accepts(row)) {
					events.add(new ReplayEvent(row.at(), row.receivedAt(), lane.roleOf(row.name()),
						lane.partitionOf(row.properties()), row.properties()));
				}
			}
			events.sort(ReplayEvent.ORDER);
			lane.replay().feed(events);
		}
	}

	private Map<String, Object> decodeProperties(String json) {
		try {
			return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {
			});
		} catch (JacksonException exception) {
			throw new IllegalStateException("Stored event properties cannot be read", exception);
		}
	}

	/**
	 * Creates one replay per lane of the rules: one per lifecycle stream, or one for an inactivity kind.
	 *
	 * @param rules the kind's rules
	 * @return the lanes, empty when the kind has no mode
	 */
	private static List<Lane> lanes(ActorRules rules) {
		if (rules.mode() == Mode.NONE) {
			return List.of();
		}
		List<Lane> lanes = new ArrayList<>();
		if (rules.mode() == Mode.LIFECYCLE) {
			for (ActorRules.Stream stream : rules.streams()) {
				lanes.add(new Lane(new SessionReplay(rules, stream), stream, List.of(), rules.partition()));
			}
		} else {
			lanes.add(new Lane(new SessionReplay(rules, null), null, rules.activity(), null));
		}
		return lanes;
	}

	/**
	 * One replay and the events it takes: a lifecycle stream's join, heartbeat, quit and switch names, or an inactivity
	 * kind's activity names.
	 *
	 * @param replay the replay the lane feeds
	 * @param stream the lifecycle stream, or {@code null} for an inactivity kind
	 * @param activity the activity names of an inactivity kind; empty when every event counts
	 * @param partition the kind's partition property, or {@code null} for an unpartitioned kind
	 */
	private static final class Lane {

		private final SessionReplay replay;
		private final ActorRules.Stream stream;
		private final Set<String> names;
		private final boolean takesEveryEvent;
		private final String partition;
		private final Set<String> propertyKeys;

		Lane(SessionReplay replay, ActorRules.Stream stream, List<String> activity, String partition) {
			this.replay = replay;
			this.stream = stream;
			this.partition = partition;
			this.takesEveryEvent = stream == null && activity.isEmpty();
			this.names = stream == null ? Set.copyOf(activity)
				: Arrays.stream(new String[] {stream.join(), stream.heartbeat(), stream.quit(), stream.switchEvent()})
					.filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
			this.propertyKeys = stream == null ? Set.of() : lifecycleKeys(stream, partition);
		}

		/**
		 * The property keys this lane reads from an event. Must match the keys {@link LifecycleTrack} reads from a
		 * stream's events; a key missing here reads as absent.
		 *
		 * @param stream the lifecycle stream
		 * @param partition the kind's partition property, or {@code null}
		 * @return the keys, in sorted order
		 */
		private static Set<String> lifecycleKeys(ActorRules.Stream stream, String partition) {
			ActorRules.StreamKeys keys = stream.keys();
			ActorRules.ActivityWindow window = keys.activity();
			Stream<String> activityKeys = window == null ? Stream.empty()
				: Stream.of(window.activeKey(), window.windowKey());
			return Stream.concat(Stream.of(ActorContextValidator.LAYER_KEY, partition, keys.partitionTo(), keys.grace()),
					activityKeys)
				.filter(Objects::nonNull)
				.collect(Collectors.toCollection(TreeSet::new));
		}

		SessionReplay replay() {
			return replay;
		}

		Set<String> propertyKeys() {
			return propertyKeys;
		}

		boolean takesEveryEvent() {
			return takesEveryEvent;
		}

		Set<String> names() {
			return names;
		}

		/**
		 * A stream reads none of the events another layer reported, even under one of its names: a server without a proxy
		 * sends {@code network.join} for its own joins, which must not open a proxy session.
		 *
		 * @param row the stored event
		 * @return whether the replay takes it
		 */
		boolean accepts(Row row) {
			if (!takesEveryEvent && !names.contains(row.name())) {
				return false;
			}
			Object layer = row.properties().get(ActorContextValidator.LAYER_KEY);
			return stream == null || layer == null || stream.layers().contains(layer.toString());
		}

		Role roleOf(String name) {
			if (stream == null) {
				return Role.EVIDENCE;
			}
			if (name.equals(stream.join())) {
				return Role.JOIN;
			}
			if (name.equals(stream.quit())) {
				return Role.QUIT;
			}
			if (name.equals(stream.heartbeat())) {
				return Role.HEARTBEAT;
			}
			return Role.MOVE;
		}

		String partitionOf(Map<String, Object> properties) {
			if (partition == null) {
				return "";
			}
			Object value = properties.get(partition);
			return value == null ? "" : value.toString();
		}
	}

	/**
	 * The position a page reads after: the last event already fed, identified by its actor and event time in milliseconds.
	 *
	 * @param actorId the actor of the last event fed
	 * @param at the event time of the last event fed, in epoch milliseconds
	 */
	private record Cursor(String actorId, long at) {
	}

	/**
	 * One stored event as the replay reads it.
	 *
	 * @param actorId the actor the event is for
	 * @param at the event time in epoch milliseconds
	 * @param receivedAt the receipt time in epoch milliseconds
	 * @param name the event name
	 * @param properties the decoded properties
	 */
	private record Row(String actorId, long at, long receivedAt, String name, Map<String, Object> properties) {

		/**
		 * Tells whether two rows are the same timestamp group: one actor at one event time.
		 *
		 * @param other the row to compare with
		 * @return whether both rows belong to the same actor and event time
		 */
		boolean sameGroup(Row other) {
			return at == other.at && actorId.equals(other.actorId);
		}
	}
}
