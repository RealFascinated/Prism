package cc.fascinated.prism.analytics.actor.document;

import cc.fascinated.prism.analytics.actor.document.Touches.Touch;
import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.analytics.clickhouse.read.RowBinaryQueries;
import cc.fascinated.prism.analytics.clickhouse.read.RowBinaryReader;
import cc.fascinated.prism.analytics.clickhouse.write.ClickHouseInserter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.springframework.stereotype.Component;

/**
 * Reads and writes what is stored of each actor in {@code actor_history} and {@code actor_recent}. The active time of
 * sessions that still run is not in either; {@link LiveSessions} has it.
 */
@Component
public class DocumentStore {

	private static final String COLUMNS = "actor_id, toInt8(scope), partition_key, own_partition, "
		+ "CAST(days, 'Array(Int32)'), first_offsets, day_hours, day_streams, CAST(activity_days, 'Array(Int32)'), "
		+ "CAST(entry_days, 'Array(Int32)'), entry_counts, session_starts, session_ends, session_streams, session_flags, "
		+ "session_reasons, session_range_counts, session_active_counts, range_starts, range_ends, active_starts, "
		+ "active_ends, touched, touch_times, mapKeys(touches), mapValues(touches)";
	private static final String OF_ACTORS = "actor_id IN {actorIds:Array(String)}";
	private static final String NEWEST = ActorPins.newest(ActorPins.PLACE, COLUMNS, COLUMNS, " AND " + OF_ACTORS, "");
	private static final String ACTORS_BEFORE = "SELECT DISTINCT actor_id FROM (SELECT actor_id, oldest_ms FROM "
		+ "actor_history WHERE " + ActorPins.BASE + " AND scope = 'actor' AND oldest_ms < {floorMs:Int64} "
		+ "UNION ALL SELECT actor_id, oldest_ms FROM actor_recent WHERE " + ActorPins.RECENT
		+ " AND scope = 'actor' AND oldest_ms < {floorMs:Int64})";
	private static final String TOUCHES = "SELECT actor_id, dimension, toUnixTimestamp64Milli(min(first_at)), "
		+ "(argMinMerge(first_state) AS state).1, state.2 FROM actor_first_touch WHERE " + ActorPins.KIND
		+ " AND revision = {rulesRevision:UInt64}%s GROUP BY actor_id, dimension ORDER BY actor_id "
		+ "SETTINGS optimize_aggregation_in_order = 1";

	private final RowBinaryQueries queries;
	private final ClickHouseInserter inserter;

	public DocumentStore(RowBinaryQueries queries, ClickHouseInserter inserter) {
		this.queries = queries;
		this.inserter = inserter;
	}

	/**
	 * What is stored of one actor.
	 *
	 * @param places  the places it was seen at
	 * @param touches its first touches, as far back as they are kept
	 */
	public record StoredActor(List<ActorPlaceDocument> places, Touches touches) {

		public static final StoredActor NOTHING = new StoredActor(List.of(), Touches.NONE);
	}

	/**
	 * @param projectId the project
	 * @param kind      the actor kind
	 * @param pins      the published state to read
	 * @param actorIds  the actors to read, few enough for one statement
	 * @return what is stored of each; an actor nothing is stored of is left out
	 */
	public Map<String, StoredActor> read(UUID projectId, String kind, ActorPins pins, Collection<String> actorIds) {
		Map<String, Object> parameters = pins.parameters(projectId, kind);
		parameters.put("actorIds", List.copyOf(actorIds));
		Map<String, StoredActor> actors = new HashMap<>();
		queries.forEach(NEWEST, parameters, (row) -> {
			String actorId = row.readString();
			ActorPlaceDocument place = readPlace(row);
			Touches touches = readTouches(row);
			StoredActor actor = actors.computeIfAbsent(actorId, (id) -> new StoredActor(new ArrayList<>(), Touches.NONE));
			if (!place.isEmpty()) {
				actor.places.add(place);
			}
			if (place.key().equals(PlaceKey.WHOLE_ACTOR)) {
				actors.put(actorId, new StoredActor(actor.places, touches));
			}
		});
		return actors;
	}

	/**
	 * @param projectId the project
	 * @param kind      the actor kind
	 * @param pins      the published state to read
	 * @param floorMs   the oldest instant that will be kept
	 * @return the actors something older is stored of
	 */
	public List<String> actorsBefore(UUID projectId, String kind, ActorPins pins, long floorMs) {
		Map<String, Object> parameters = pins.parameters(projectId, kind);
		parameters.put("floorMs", floorMs);
		List<String> actorIds = new ArrayList<>();
		queries.forEach(ACTORS_BEFORE, parameters, (row) -> actorIds.add(row.readString()));
		return actorIds;
	}

	/**
	 * Reads first touches from the events themselves, which can be further than what is published.
	 *
	 * @param projectId     the project
	 * @param kind          the actor kind
	 * @param rulesRevision the rules whose acquisition dimensions are read
	 * @param actorIds      the actors to read, few enough for one statement
	 * @param consumer      called with every actor that has a first touch
	 */
	public void readTouches(UUID projectId, String kind, long rulesRevision, Collection<String> actorIds,
		BiConsumer<String, Touches> consumer) {
		readTouches(projectId, kind, rulesRevision, " AND " + OF_ACTORS, Map.of("actorIds", List.copyOf(actorIds)), consumer);
	}

	/**
	 * Reads first touches like {@link #readTouches(UUID, String, long, Collection, BiConsumer)}, holding one actor at a time.
	 *
	 * @param projectId     the project
	 * @param kind          the actor kind
	 * @param rulesRevision the rules whose acquisition dimensions are read
	 * @param shard         the actors to read
	 * @param consumer      called with every actor that has a first touch
	 */
	public void readTouches(UUID projectId, String kind, long rulesRevision, ActorShard shard,
		BiConsumer<String, Touches> consumer) {
		readTouches(projectId, kind, rulesRevision, shard.condition(), Map.of("shard", shard.index(), "shards", shard.count()),
			consumer);
	}

	private void readTouches(UUID projectId, String kind, long rulesRevision, String condition, Map<String, Object> chosen,
		BiConsumer<String, Touches> consumer) {
		Map<String, Object> parameters = new HashMap<>(chosen);
		parameters.put("projectId", projectId.toString());
		parameters.put("actorKind", kind);
		parameters.put("rulesRevision", rulesRevision);
		Map<String, Touch> first = new HashMap<>();
		String[] current = {null};
		queries.forEach(TOUCHES.formatted(condition), parameters, (row) -> {
			String actorId = row.readSharedString();
			if (!actorId.equals(current[0])) {
				if (current[0] != null) {
					consumer.accept(current[0], new Touches(Map.copyOf(first)));
				}
				first.clear();
				current[0] = actorId;
			}
			String dimension = row.readSharedString();
			long at = row.readInt64();
			boolean named = row.readByte() != 0;
			String value = row.readSharedString();
			first.put(dimension, new Touch(at, named ? value : null));
		});
		if (current[0] != null) {
			consumer.accept(current[0], new Touches(Map.copyOf(first)));
		}
	}


	/**
	 * @param rows complete rows of {@code actor_history}
	 */
	public void insertHistory(DocumentRows rows) {
		insert("actor_history", DocumentRows.COLUMNS, rows);
	}

	/**
	 * @param rows changed rows with the revision that will publish them
	 */
	public void insertRecent(DocumentRows rows) {
		insert("actor_recent", DocumentRows.RECENT_COLUMNS, rows);
	}

	private void insert(String table, List<String> columns, DocumentRows rows) {
		if (rows.count() > 0) {
			inserter.insertGroup(table, columns, rows.encoded(), "");
		}
	}

	private static ActorPlaceDocument readPlace(RowBinaryReader row) {
		PlaceKey key = new PlaceKey(row.readByte(), row.readSharedString(), row.readSharedString());
		return new ActorPlaceDocument(key, readDays(row), readSessions(row));
	}

	private static Touches readTouches(RowBinaryReader row) {
		String[] dimensions = row.readStringArray();
		long[] times = row.readInt64Array();
		String[] named = row.readStringArray();
		String[] values = row.readStringArray();
		if (times.length == 0) {
			return Touches.NONE;
		}
		Map<String, Touch> first = HashMap.newHashMap(times.length);
		int next = 0;
		for (int index = 0; index < times.length; index++) {
			boolean hasValue = next < named.length && named[next].equals(dimensions[index]);
			first.put(dimensions[index], new Touch(times[index], hasValue ? values[next++] : null));
		}
		return new Touches(Map.copyOf(first));
	}

	private static PlaceDays readDays(RowBinaryReader row) {
		int[] seenDays = row.readInt32Array();
		int[] firsts = row.readInt32Array();
		int[] hours = row.readInt32Array();
		int[] streams = row.readInt32Array();
		int[] activityDays = row.readInt32Array();
		int[] entryDays = row.readInt32Array();
		int[] entryCounts = row.readInt32Array();
		if (seenDays.length + activityDays.length + entryDays.length == 0) {
			return PlaceDays.NONE;
		}
		TreeMap<Integer, int[]> positions = new TreeMap<>();
		int[][] sources = {seenDays, activityDays, entryDays};
		for (int source = 0; source < sources.length; source++) {
			for (int index = 0; index < sources[source].length; index++) {
				positions.computeIfAbsent(sources[source][index], (day) -> new int[] {-1, -1, -1})[source] = index;
			}
		}
		PlaceDays days = PlaceDays.ofSize(positions.size());
		int index = 0;
		for (Map.Entry<Integer, int[]> day : positions.entrySet()) {
			int seen = day.getValue()[0];
			days.days()[index] = day.getKey();
			days.firsts()[index] = seen < 0 ? -1 : firsts[seen];
			days.hours()[index] = seen < 0 ? 0 : hours[seen];
			days.streams()[index] = seen < 0 ? 0 : streams[seen];
			days.active()[index] = day.getValue()[1] >= 0;
			days.entries()[index] = day.getValue()[2] < 0 ? 0 : entryCounts[day.getValue()[2]];
			index++;
		}
		return days;
	}

	private static PlaceSessions readSessions(RowBinaryReader row) {
		long[] starts = row.readInt64Array();
		long[] ends = row.readInt64Array();
		String[] streams = row.readStringArray();
		byte[] flags = row.readByteArray();
		byte[] reasonCodes = row.readByteArray();
		int[] connectedEnds = summed(row.readInt32Array());
		int[] activeEnds = summed(row.readInt32Array());
		long[] connected = pairs(row.readInt64Array(), row.readInt64Array());
		long[] active = pairs(row.readInt64Array(), row.readInt64Array());
		if (starts.length == 0) {
			return PlaceSessions.NONE;
		}
		CloseReason[] reasons = new CloseReason[starts.length];
		for (int index = 0; index < reasons.length; index++) {
			reasons[index] = CloseReason.values()[reasonCodes[index] - 1];
		}
		return new PlaceSessions(starts, ends, streams, flags, reasons, connectedEnds, activeEnds, connected, active);
	}

	private static int[] summed(int[] counts) {
		for (int index = 1; index < counts.length; index++) {
			counts[index] += counts[index - 1];
		}
		return counts;
	}

	private static long[] pairs(long[] starts, long[] ends) {
		long[] pairs = new long[2 * starts.length];
		for (int index = 0; index < starts.length; index++) {
			pairs[2 * index] = starts[index];
			pairs[2 * index + 1] = ends[index];
		}
		return pairs;
	}
}
