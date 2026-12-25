package cc.fascinated.prism.analytics.actor.service.session;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.service.session.ReplayEvent.Role;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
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
import java.util.UUID;
import java.util.stream.Collectors;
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
	 * Rows per page when the events of one actor are read. A page is held as decoded rows at about 1.6 KB per event
	 * with large properties, so 50k bounds one page to about 80 MB of heap. It is large enough that an actor of 35k
	 * events is read in one query instead of four, which removes the repeated re-read of the table tail.
	 */
	static final int PAGE_SIZE_LIMIT = 50_000;

	private static final String PAGE_QUERY = "SELECT toUnixTimestamp64Milli(timestamp) AS at_ms, "
		+ "toUnixTimestamp64Milli(received_at) AS received_ms, event_name, toJSONString(properties) AS properties_json "
		+ "FROM events WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
		+ "AND actor_id = {actorId:String} AND timestamp >= fromUnixTimestamp64Milli({from:Int64}) "
		+ "AND timestamp < fromUnixTimestamp64Milli({until:Int64}) "
		+ "AND timestamp >= fromUnixTimestamp64Milli({floor:Int64}) "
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

		long cursor = floor;
		while (true) {
			List<Row> page = readPage(projectId, actorKind, actorId, filter, cursor, horizon + 1, floor, horizon,
				PAGE_SIZE_LIMIT);
			if (page.size() < PAGE_SIZE_LIMIT) {
				feed(lanes, page);
				break;
			}
			long lastAt = page.getLast().at();
			if (page.getFirst().at() == lastAt) {
				List<Row> wholeGroup = readPage(projectId, actorKind, actorId, filter, lastAt, lastAt + 1, floor,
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

	private List<Row> readPage(UUID projectId, String actorKind, String actorId, List<String> names, long from,
		long until, long floor, long horizon, long limit) {
		List<Row> rows = new ArrayList<>();
		for (GenericRecord record : client.queryAll(PAGE_QUERY, Map.of("projectId", projectId.toString(),
			"actorKind", actorKind, "actorId", actorId, "names", names, "from", from, "until", until, "floor", floor,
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

		Lane(SessionReplay replay, ActorRules.Stream stream, List<String> activity, String partition) {
			this.replay = replay;
			this.stream = stream;
			this.partition = partition;
			this.takesEveryEvent = stream == null && activity.isEmpty();
			this.names = stream == null ? Set.copyOf(activity)
				: Arrays.stream(new String[] {stream.join(), stream.heartbeat(), stream.quit(), stream.switchEvent()})
					.filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
		}

		SessionReplay replay() {
			return replay;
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
