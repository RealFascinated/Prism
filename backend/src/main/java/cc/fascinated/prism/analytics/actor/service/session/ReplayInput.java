package cc.fascinated.prism.analytics.actor.service.session;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.service.session.ReplayEvent.Role;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * Streams one actor's retained events into the replays of its kind, in replay order, one page at a time. Events are read
 * up to the receipt watermark and the event-time horizon, and a page never ends inside a group of equal timestamps: the
 * group is re-read whole in the next page, so ties are ordered by {@link ReplayEvent#ORDER} across page boundaries and
 * no event is fed twice.
 */
@Component
public class ReplayInput {

	/**
	 * Rows per page when the events of one actor are read. Every page scans the actor's remaining events again, so a small
	 * page makes a long history slow, while a page is held in memory whole, so it cannot grow without limit.
	 */
	static final int PAGE_SIZE_LIMIT = 50_000;

	private static final String PAGE_QUERY_HEAD = "SELECT toUnixTimestamp64Milli(timestamp) AS at_ms, "
		+ "toUnixTimestamp64Milli(received_at) AS received_ms, event_name, ";

	private static final String PAGE_QUERY_TAIL = " AS properties_json "
		+ "FROM events WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND actor_id = {actorId:String} AND timestamp >= fromUnixTimestamp64Milli({from:Int64}) "
		+ "AND timestamp < fromUnixTimestamp64Milli({until:Int64}) "
		+ "AND received_at < fromUnixTimestamp64Milli({horizon:Int64}) "
		+ "AND (empty({names:Array(String)}) OR has({names:Array(String)}, event_name)) "
		+ "ORDER BY timestamp LIMIT {limit:UInt64}";

	private final Client client;
	private final ObjectMapper objectMapper;

	/**
	 * Creates the input.
	 *
	 * @param client the default ClickHouse client
	 * @param objectMapper decodes the event properties
	 */
	public ReplayInput(Client client, ObjectMapper objectMapper) {
		this.client = client;
		this.objectMapper = objectMapper;
	}

	/**
	 * Replays every retained event of one actor under the kind's rules and returns one result per replay, in the order
	 * the rules declare their streams. A kind with no mode has no replays and no results.
	 *
	 * @param projectId the project the actor belongs to
	 * @param actorKind the actor kind
	 * @param actorId the actor
	 * @param rules the rules to replay under
	 * @param floor the oldest event time that is still retained, in epoch milliseconds
	 * @param horizon the receipt watermark and event-time horizon, in epoch milliseconds; only events at or before it are
	 *                replayed
	 * @return the replay results, one per stream or one for an inactivity kind
	 */
	public List<SessionReplay.Result> replayActor(UUID projectId, String actorKind, String actorId, ActorRules rules,
		long floor, long horizon) {
		List<Lane> lanes = lanes(rules);
		if (lanes.isEmpty()) {
			return List.of();
		}
		List<String> filter = queriedNames(lanes);
		String pageQuery = pageQuery(lanes);

		long cursor = floor;
		while (true) {
			List<Row> page = readPage(pageQuery, projectId, actorKind, actorId, filter, cursor, horizon + 1,
				horizon, PAGE_SIZE_LIMIT);
			if (page.size() < PAGE_SIZE_LIMIT) {
				feed(lanes, page);
				break;
			}
			long lastAt = page.getLast().at();
			if (page.getFirst().at() == lastAt) {
				List<Row> wholeGroup = readPage(pageQuery, projectId, actorKind, actorId, filter, lastAt, lastAt + 1,
					horizon, Long.MAX_VALUE);
				feed(lanes, wholeGroup);
				cursor = lastAt + 1;
				continue;
			}
			List<Row> complete = page.stream().filter((row) -> row.at() < lastAt).toList();
			feed(lanes, complete);
			cursor = lastAt;
		}
		return lanes.stream().map((lane) -> lane.replay().finish(horizon)).toList();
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

	private List<Row> readPage(String pageQuery, UUID projectId, String actorKind, String actorId, List<String> names,
		long from, long until, long horizon, long limit) {
		List<Row> rows = new ArrayList<>();
		for (GenericRecord record : client.queryAll(pageQuery, Map.of("projectId", projectId.toString(),
			"actorKind", actorKind, "actorId", actorId, "names", names, "from", from, "until", until,
			"horizon", horizon, "limit", limit), ClickHouseQuerySettings.withoutStatistics())) {
			rows.add(new Row(record.getLong("at_ms"), record.getLong("received_ms"), record.getString("event_name"),
				ReplayEvent.canonicalProperties(decodeProperties(record.getString("properties_json")))));
		}
		return rows;
	}

	/**
	 * Feeds one page of complete timestamp groups to every lane, each lane in replay order.
	 *
	 * @param lanes the replays
	 * @param page the rows, in timestamp order
	 */
	private static void feed(List<Lane> lanes, List<Row> page) {
		for (Lane lane : lanes) {
			List<ReplayEvent> events = new ArrayList<>();
			for (Row row : page) {
				if (lane.accepts(row.name())) {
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
			return Stream.concat(Stream.of(partition, keys.partitionTo(), keys.grace()), activityKeys)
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

		boolean accepts(String name) {
			return takesEveryEvent || names.contains(name);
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
	 * One stored event as the replay reads it.
	 *
	 * @param at the event time in epoch milliseconds
	 * @param receivedAt the receipt time in epoch milliseconds
	 * @param name the event name
	 * @param properties the decoded properties
	 */
	private record Row(long at, long receivedAt, String name, Map<String, Object> properties) {
	}
}
