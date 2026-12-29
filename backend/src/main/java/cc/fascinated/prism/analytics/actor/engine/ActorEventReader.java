package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.document.ActorShard;
import cc.fascinated.prism.analytics.actor.engine.KindHead.KindKey;
import cc.fascinated.prism.analytics.actor.service.session.replay.ActorEvent;
import cc.fascinated.prism.analytics.clickhouse.read.RowBinaryQueries;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/**
 * Streams stored actor events out of ClickHouse. Every read is bounded by ingest group, so it returns exactly the events
 * of the groups the caller asked for, and it reads only the names and properties a {@link KindPlan} uses.
 */
@Component
public class ActorEventReader {

	private static final String BASE_COLUMNS = "actor_id, event_name, toUnixTimestamp64Milli(timestamp) AS at_ms, "
		+ "toUnixTimestamp64Milli(received_at) AS received_ms, ingest_group";
	private static final String OF_ACTORS = " AND actor_id IN {actorIds:Array(String)} "
		+ "AND timestamp >= fromUnixTimestamp64Milli({earliest:Int64}) AND ingest_group <= {upTo:UInt64} "
		+ "AND toUnixTimestamp64Milli(timestamp) >= transform(actor_id, {actorIds:Array(String)}, "
		+ "{starts:Array(Int64)}, toInt64(0))";

	private final RowBinaryQueries queries;

	/**
	 * Creates the reader.
	 *
	 * @param queries reads events in bulk
	 */
	public ActorEventReader(RowBinaryQueries queries) {
		this.queries = queries;
	}

	/**
	 * Reads the events of all given kinds in a range of ingest groups, in no particular order.
	 *
	 * @param after the group before the range
	 * @param upTo the last group of the range
	 * @param plans the plan of every kind to read
	 * @param consumer receives each event
	 */
	public void readGroups(long after, long upTo, Collection<KindPlan> plans, Consumer<ActorEvent> consumer) {
		Set<String> names = new TreeSet<>();
		Set<String> keys = new TreeSet<>();
		Set<String> kindsReadWhole = new TreeSet<>();
		for (KindPlan plan : plans) {
			names.addAll(plan.names());
			keys.addAll(plan.propertyKeys());
			if (plan.names().isEmpty()) {
				kindsReadWhole.add(plan.rules().kind());
			}
		}
		String sql = "SELECT project_id, actor_kind, " + BASE_COLUMNS + valueColumns(keys)
			+ " FROM events WHERE ingest_group > {after:Int64} AND ingest_group <= {upTo:UInt64} AND actor_id != '' "
			+ "AND (event_name IN {names:Array(String)} OR actor_kind IN {kindsReadWhole:Array(String)})";
		stream(sql, Map.of("after", after, "upTo", upTo, "names", List.copyOf(names),
			"kindsReadWhole", List.copyOf(kindsReadWhole)), keys, null, null, consumer);
	}

	/**
	 * Reads the events of one kind in a range of ingest groups, in no particular order.
	 *
	 * @param projectId the project
	 * @param actorKind the kind
	 * @param plan the kind's plan
	 * @param after the group before the range
	 * @param upTo the last group of the range
	 * @param consumer receives each event
	 */
	public void readGroups(UUID projectId, String actorKind, KindPlan plan, long after, long upTo,
		Consumer<ActorEvent> consumer) {
		Map<String, Object> parameters = parameters(projectId, actorKind, plan);
		parameters.put("after", after);
		parameters.put("upTo", upTo);
		stream(kindQuery(plan, " AND ingest_group > {after:Int64} AND ingest_group <= {upTo:UInt64}"), parameters,
			plan.propertyKeys(), projectId, actorKind, consumer);
	}

	/**
	 * Reads some of a kind's actors over a range of event time, in no particular order.
	 *
	 * @param projectId the project
	 * @param actorKind the kind
	 * @param plan the kind's plan
	 * @param slice what to read
	 * @param consumer receives each event
	 */
	public void readSlice(UUID projectId, String actorKind, KindPlan plan, Slice slice, Consumer<ActorEvent> consumer) {
		Map<String, Object> parameters = parameters(projectId, actorKind, plan);
		parameters.put("fromMs", slice.fromMs());
		parameters.put("toMs", slice.toMs());
		parameters.put("upTo", slice.upTo());
		parameters.put("shard", slice.shard().index());
		parameters.put("shards", slice.shard().count());
		stream(kindQuery(plan, " AND timestamp >= fromUnixTimestamp64Milli({fromMs:Int64}) "
			+ "AND timestamp < fromUnixTimestamp64Milli({toMs:Int64}) AND ingest_group <= {upTo:UInt64}"
			+ slice.shard().condition()), parameters, plan.propertyKeys(), projectId, actorKind, consumer);
	}

	/**
	 * A range of event time of some actors.
	 *
	 * @param fromMs the inclusive start in epoch milliseconds
	 * @param toMs the exclusive end in epoch milliseconds
	 * @param upTo the last ingest group to read
	 * @param shard the actors
	 */
	public record Slice(long fromMs, long toMs, long upTo, ActorShard shard) {
	}

	/**
	 * Reads the events of single actors, each from its own time on, in no particular order.
	 *
	 * @param projectId the project
	 * @param actorKind the kind
	 * @param plan the kind's plan
	 * @param readFrom the inclusive event time each actor is read from, by actor ID
	 * @param upTo the last ingest group to read
	 * @param most how many events to read at most
	 * @param consumer receives each event
	 */
	public void readActors(UUID projectId, String actorKind, KindPlan plan, Map<String, Long> readFrom, long upTo,
		long most, Consumer<ActorEvent> consumer) {
		Map<String, Object> parameters = actorParameters(projectId, actorKind, plan, readFrom, upTo);
		parameters.put("most", most);
		stream(kindQuery(plan, OF_ACTORS + " LIMIT {most:UInt64}"), parameters, plan.propertyKeys(), projectId, actorKind,
			consumer);
	}

	/**
	 * Counts the events that {@link #readActors} would read without a limit.
	 *
	 * @param projectId the project
	 * @param actorKind the kind
	 * @param plan the kind's plan
	 * @param readFrom the inclusive event time each actor is read from, by actor ID
	 * @param upTo the last ingest group to read
	 * @return the number of events by actor ID, without the actors that have none
	 */
	Map<String, Long> countActors(UUID projectId, String actorKind, KindPlan plan, Map<String, Long> readFrom,
		long upTo) {
		Map<String, Long> events = new HashMap<>();
		queries.forEach("SELECT actor_id, toInt64(count())" + fromKind(plan) + OF_ACTORS + " GROUP BY actor_id",
			actorParameters(projectId, actorKind, plan, readFrom, upTo),
			(row) -> events.put(row.readString(), row.readInt64()));
		return events;
	}

	private static Map<String, Object> actorParameters(UUID projectId, String actorKind, KindPlan plan,
		Map<String, Long> readFrom, long upTo) {
		List<String> actorIds = List.copyOf(readFrom.keySet());
		List<Long> starts = actorIds.stream().map(readFrom::get).toList();
		Map<String, Object> parameters = parameters(projectId, actorKind, plan);
		parameters.put("actorIds", actorIds);
		parameters.put("starts", starts);
		parameters.put("earliest", starts.stream().mapToLong(Long::longValue).min().orElse(0));
		parameters.put("upTo", upTo);
		return parameters;
	}

	/**
	 * Finds the actors with recent events.
	 *
	 * @param projectId the project
	 * @param actorKind the actor kind
	 * @param plan      the plan of the kind
	 * @param sinceMs   the oldest event time to look at, in epoch milliseconds
	 * @param upTo      the last ingest group to read
	 * @return per actor the time of its first event since then
	 */
	Map<String, Long> actorsSince(UUID projectId, String actorKind, KindPlan plan, long sinceMs, long upTo) {
		Map<String, Object> parameters = parameters(projectId, actorKind, plan);
		parameters.put("sinceMs", sinceMs);
		parameters.put("upTo", upTo);
		Map<String, Long> firstEvents = new HashMap<>();
		queries.forEach("SELECT actor_id, toUnixTimestamp64Milli(min(timestamp))" + fromKind(plan)
			+ " AND timestamp >= fromUnixTimestamp64Milli({sinceMs:Int64}) AND ingest_group <= {upTo:UInt64} "
			+ "GROUP BY actor_id", parameters, (row) -> firstEvents.put(row.readString(), row.readInt64()));
		return firstEvents;
	}

	/**
	 * Finds the kinds with events that lie in the future of what is published of any of them.
	 *
	 * @param sinceMs the oldest watermark, in epoch milliseconds
	 * @return per kind the time of its newest event since then
	 */
	Map<KindKey, Long> newestEvents(long sinceMs) {
		Map<KindKey, Long> newest = new HashMap<>();
		queries.forEach("SELECT project_id, toString(actor_kind), toUnixTimestamp64Milli(max(timestamp)) FROM events WHERE "
			+ "timestamp > fromUnixTimestamp64Milli({sinceMs:Int64}) AND actor_id != '' GROUP BY project_id, actor_kind",
			Map.of("sinceMs", sinceMs),
			(row) -> newest.put(new KindKey(row.readUuid(), row.readSharedString()), row.readInt64()));
		return newest;
	}

	/**
	 * Counts the events of a kind.
	 *
	 * @param projectId the project
	 * @param actorKind the kind
	 * @param plan the kind's plan
	 * @param fromMs the inclusive event time to count from, in epoch milliseconds
	 * @return the number of events by the start of their hour in epoch milliseconds, without empty hours
	 */
	SortedMap<Long, Long> eventsByHour(UUID projectId, String actorKind, KindPlan plan, long fromMs) {
		Map<String, Object> parameters = parameters(projectId, actorKind, plan);
		parameters.put("fromMs", fromMs);
		SortedMap<Long, Long> events = new TreeMap<>();
		queries.forEach("SELECT toInt64(intDiv(toUnixTimestamp64Milli(timestamp), 3600000) * 3600000) AS hour_ms, "
			+ "toInt64(count())" + fromKind(plan)
			+ " AND timestamp >= fromUnixTimestamp64Milli({fromMs:Int64}) GROUP BY hour_ms", parameters,
			(row) -> events.put(row.readInt64(), row.readInt64()));
		return events;
	}

	private static Map<String, Object> parameters(UUID projectId, String actorKind, KindPlan plan) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("projectId", projectId.toString());
		parameters.put("actorKind", actorKind);
		parameters.put("names", List.copyOf(plan.names()));
		return parameters;
	}

	private static String kindQuery(KindPlan plan, String filter) {
		return "SELECT " + BASE_COLUMNS + valueColumns(plan.propertyKeys()) + fromKind(plan) + filter;
	}

	private static String fromKind(KindPlan plan) {
		return " FROM events WHERE " + ActorPins.KIND + " AND actor_id != ''"
			+ (plan.names().isEmpty() ? "" : " AND event_name IN {names:Array(String)}");
	}

	private static String valueColumns(Collection<String> keys) {
		StringBuilder columns = new StringBuilder();
		int index = 0;
		for (String key : keys) {
			columns.append(", toString(properties.").append(ClickHouseSql.quoteIdentifier(key)).append(") AS value_")
				.append(index++);
		}
		return columns.toString();
	}

	/**
	 * Runs a read and hands over its rows. The server holds the answer until the query is finished, so a failure is an
	 * error and never a stream that ends early.
	 */
	private void stream(String sql, Map<String, Object> parameters, Collection<String> keys, UUID projectId,
		String actorKind, Consumer<ActorEvent> consumer) {
		Map<String, Integer> positions = new HashMap<>();
		for (String key : keys) {
			positions.put(key, positions.size());
		}
		int valueCount = positions.size();
		queries.forEach(sql, parameters, (row) -> {
			UUID ofProject = projectId != null ? projectId : row.readUuid();
			String ofKind = actorKind != null ? actorKind : row.readSharedString();
			String actorId = row.readSharedString();
			String name = row.readSharedString();
			long at = row.readInt64();
			long receivedAt = row.readInt64();
			long group = row.readInt64();
			String[] values = new String[valueCount];
			for (int index = 0; index < valueCount; index++) {
				String value = row.readSharedString();
				values[index] = value.isEmpty() ? null : value;
			}
			consumer.accept(new ActorEvent(ofProject, ofKind, actorId, group, name, at, receivedAt, positions, values));
		});
	}
}
