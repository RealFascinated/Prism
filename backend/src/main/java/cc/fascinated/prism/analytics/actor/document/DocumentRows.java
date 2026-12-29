package cc.fascinated.prism.analytics.actor.document;

import cc.fascinated.prism.analytics.actor.document.Touches.Touch;
import cc.fascinated.prism.analytics.clickhouse.write.EncodedRows;
import cc.fascinated.prism.analytics.clickhouse.write.RowBinaryBuffer;
import cc.fascinated.prism.common.time.UtcDays;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Rows of {@code actor_history} or {@code actor_recent} collected for one insert, encoded as they are added.
 */
public final class DocumentRows {

	/** The columns of {@code actor_history}, in the order rows are written. */
	public static final List<String> COLUMNS = List.of("generation", "project_id", "actor_kind", "scope", "partition_key",
		"own_partition", "actor_id", "oldest_ms", "last_day", "days", "first_offsets", "day_hours", "day_streams",
		"activity_days", "entry_days", "entry_counts", "first_entry", "session_starts", "session_ends",
		"session_connected", "session_active", "session_streams", "session_flags", "session_reasons",
		"session_range_counts", "session_active_counts", "range_starts", "range_ends", "range_streams", "active_starts",
		"active_ends", "touched", "touch_times", "touches");
	static final List<String> RECENT_COLUMNS =
		Stream.concat(Stream.of("generation", "revision"), COLUMNS.stream().skip(1)).toList();

	private static final int INITIAL_BYTES = 64 * 1024;

	private final RowBinaryBuffer buffer = new RowBinaryBuffer(INITIAL_BYTES);
	private int count;

	/**
	 * Whose rows are added and which readers see them.
	 *
	 * @param projectId  the project
	 * @param kind       the actor kind
	 * @param generation the generation they belong to
	 * @param revision   the revision that publishes them, null for rows of {@code actor_history}
	 * @param floorDay   the oldest day that is kept
	 * @param floorBefore the oldest day that was kept when the rows were last written
	 */
	public record Target(UUID projectId, String kind, long generation, Long revision, int floorDay, int floorBefore) {
	}

	/**
	 * Adds the rows of an actor that are not the same any more.
	 *
	 * @param target where they go
	 * @param before the actor as it was last written, empty when it never was
	 * @param after  the actor as it is now
	 */
	public void add(Target target, ActorDocument before, ActorDocument after) {
		long floorMs = target.floorDay * UtcDays.DAY_MILLIS;
		boolean everyRow = before.firstEntry() != after.firstEntry()
			|| !before.touches().from(target.floorBefore * UtcDays.DAY_MILLIS).equals(after.touches().from(floorMs));
		for (ActorPlaceDocument place : after.places()) {
			ActorPlaceDocument written = before.place(place.key());
			if (everyRow || written == null || !written.hasSameRow(place)) {
				add(target, after, place, floorMs);
			}
		}
		for (ActorPlaceDocument gone : before.places()) {
			if (after.place(gone.key()) == null && !gone.key().equals(PlaceKey.WHOLE_ACTOR)) {
				add(target, ActorDocument.empty(after.actorId()), ActorPlaceDocument.empty(gone.key()), floorMs);
			}
		}
		if (after.place(PlaceKey.WHOLE_ACTOR) == null && (everyRow || before.place(PlaceKey.WHOLE_ACTOR) != null)) {
			add(target, after, ActorPlaceDocument.empty(PlaceKey.WHOLE_ACTOR), floorMs);
		}
	}

	private void add(Target target, ActorDocument actor, ActorPlaceDocument place, long floorMs) {
		PlaceDays days = place.days();
		PlaceSessions sessions = place.sessions();
		buffer.writeInt64(target.generation);
		if (target.revision != null) {
			buffer.writeInt64(target.revision);
		}
		buffer.writeUuid(target.projectId);
		buffer.writeString(target.kind);
		buffer.writeByte(place.key().scope());
		buffer.writeString(place.key().partitionKey());
		buffer.writeString(place.key().ownPartition());
		buffer.writeString(actor.actorId());
		Touches touches = actor.touches().from(floorMs);
		buffer.writeInt64(oldest(days, sessions, touches));
		buffer.writeUInt16(lastDay(days, sessions));
		writeDays(days);
		buffer.writeUInt16(actor.firstEntry());
		writeSessions(sessions);
		writeTouches(touches, place.key().scope() == PlaceKey.ACTOR);
		count++;
	}

	private static long oldest(PlaceDays days, PlaceSessions sessions, Touches touches) {
		long oldest = touches.earliest();
		if (days.size() > 0) {
			oldest = Math.min(oldest, days.days()[0] * UtcDays.DAY_MILLIS);
		}
		return sessions.size() > 0 ? Math.min(oldest, sessions.starts()[0]) : oldest;
	}

	private static int lastDay(PlaceDays days, PlaceSessions sessions) {
		long last = days.size() > 0 ? days.days()[days.size() - 1] : 0;
		for (long end : sessions.ends()) {
			last = Math.max(last, end / UtcDays.DAY_MILLIS);
		}
		return (int) last;
	}

	private void writeDays(PlaceDays days) {
		int seen = 0;
		int active = 0;
		int entered = 0;
		for (int index = 0; index < days.size(); index++) {
			seen += days.hours()[index] != 0 ? 1 : 0;
			active += days.active()[index] ? 1 : 0;
			entered += days.entries()[index] != 0 ? 1 : 0;
		}
		buffer.writeArraySize(seen);
		for (int index = 0; index < days.size(); index++) {
			if (days.hours()[index] != 0) {
				buffer.writeUInt16(days.days()[index]);
			}
		}
		for (int[] values : new int[][] {days.firsts(), days.hours(), days.streams()}) {
			buffer.writeArraySize(seen);
			for (int index = 0; index < days.size(); index++) {
				if (days.hours()[index] != 0) {
					buffer.writeInt32(values[index]);
				}
			}
		}
		buffer.writeArraySize(active);
		for (int index = 0; index < days.size(); index++) {
			if (days.active()[index]) {
				buffer.writeUInt16(days.days()[index]);
			}
		}
		buffer.writeArraySize(entered);
		for (int index = 0; index < days.size(); index++) {
			if (days.entries()[index] != 0) {
				buffer.writeUInt16(days.days()[index]);
			}
		}
		buffer.writeArraySize(entered);
		for (int entries : days.entries()) {
			if (entries != 0) {
				buffer.writeInt32(entries);
			}
		}
	}

	private void writeSessions(PlaceSessions sessions) {
		int size = sessions.size();
		writeInt64s(sessions.starts(), 0, 1);
		writeInt64s(sessions.ends(), 0, 1);
		buffer.writeArraySize(size);
		for (int session = 0; session < size; session++) {
			buffer.writeInt64(PlaceSessions.total(sessions.connected(), sessions.firstConnected(session),
				sessions.connectedEnds()[session]));
		}
		buffer.writeArraySize(size);
		int activeRanges = 0;
		for (int session = 0; session < size; session++) {
			int first = sessions.firstActive(session);
			int end = sessions.isLive(session) ? first : sessions.activeEnds()[session];
			buffer.writeInt64(PlaceSessions.total(sessions.active(), first, end));
			activeRanges += end - first;
		}
		buffer.writeArraySize(size);
		for (String stream : sessions.streams()) {
			buffer.writeString(stream);
		}
		buffer.writeArraySize(size);
		for (byte flags : sessions.flags()) {
			buffer.writeByte(flags);
		}
		buffer.writeArraySize(size);
		for (int session = 0; session < size; session++) {
			buffer.writeByte(sessions.reasons()[session].ordinal() + 1);
		}
		buffer.writeArraySize(size);
		for (int session = 0; session < size; session++) {
			buffer.writeInt32(sessions.connectedEnds()[session] - sessions.firstConnected(session));
		}
		buffer.writeArraySize(size);
		for (int session = 0; session < size; session++) {
			buffer.writeInt32(sessions.isLive(session) ? 0 : sessions.activeEnds()[session] - sessions.firstActive(session));
		}
		writeInt64s(sessions.connected(), 0, 2);
		writeInt64s(sessions.connected(), 1, 2);
		buffer.writeArraySize(sessions.connected().length / 2);
		for (int session = 0; session < size; session++) {
			for (int range = sessions.firstConnected(session); range < sessions.connectedEnds()[session]; range++) {
				buffer.writeString(sessions.streams()[session]);
			}
		}
		for (int bound = 0; bound < 2; bound++) {
			buffer.writeArraySize(activeRanges);
			for (int session = 0; session < size; session++) {
				for (int range = sessions.firstActive(session);
					!sessions.isLive(session) && range < sessions.activeEnds()[session]; range++) {
					buffer.writeInt64(sessions.active()[2 * range + bound]);
				}
			}
		}
	}

	private void writeInt64s(long[] values, int from, int step) {
		buffer.writeArraySize(values.length / step);
		for (int index = from; index < values.length; index += step) {
			buffer.writeInt64(values[index]);
		}
	}

	private void writeTouches(Touches touches, boolean withTimes) {
		TreeMap<String, Touch> first = new TreeMap<>(touches.first());
		buffer.writeArraySize(first.size());
		first.keySet().forEach(buffer::writeString);
		buffer.writeArraySize(withTimes ? first.size() : 0);
		if (withTimes) {
			first.values().forEach((touch) -> buffer.writeInt64(touch.at()));
		}
		first.values().removeIf((touch) -> touch.value() == null);
		buffer.writeArraySize(first.size());
		first.forEach((dimension, touch) -> {
			buffer.writeString(dimension);
			buffer.writeString(touch.value());
		});
	}

	/**
	 * @return the number of rows
	 */
	public int count() {
		return count;
	}

	/**
	 * @return the size of the encoded rows
	 */
	public int bytes() {
		return buffer.length();
	}

	EncodedRows encoded() {
		return new EncodedRows(buffer.bytes(), buffer.length(), count);
	}
}
