package cc.fascinated.prism.analytics.query.compiler.actor.source;

import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorDays;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Builds a relation with one row per actor and a column for each fact a query asks for.
 * <p>
 * Everything known of an actor at one place is one stored row: the one of the history, or for an actor something happened
 * to since then the newest one written about it. A session that is still open is stored as one without an end,
 * so every fact about sessions is cut off at the horizon.
 * <p>
 * The statement must bind {@code scanFrom}, {@code relationEnd}, {@code horizonMs} and the pins.
 */
public final class ActorRows {

	/** What {@link #firstSeen} and {@link #firstConnected} give for an actor nothing was seen of. */
	public static final String NEVER = "toInt64(9223372036854775807)";

	private static final String HORIZON = "{horizonMs:Int64}";
	private static final String IN_RANGE = "day >= toUInt16({scanFrom:Date}) AND day < toUInt16({relationEnd:Date})";

	private record Column(String name, String value, String merge) {
	}

	private final ActorPlace place;
	private final String stream;
	private final List<Column> columns = new ArrayList<>();
	private final List<String> conditions = new ArrayList<>();
	private String since;

	/**
	 * @param place  where the actors are observed; actors never seen there have no row
	 * @param stream the stream whose sessions count, or {@code null} for every stream
	 */
	public ActorRows(ActorPlace place, String stream) {
		this.place = place;
		this.stream = stream;
	}

	/**
	 * Keeps only some actors.
	 *
	 * @param actorCondition a condition over {@code actor_id}, or {@code null} for every actor
	 * @return this
	 */
	public ActorRows where(String actorCondition) {
		if (actorCondition != null) {
			conditions.add("(" + actorCondition + ")");
		}
		return this;
	}

	/**
	 * Allows leaving out actors nothing was seen of since a day, which are then not read. Only for a statement whose answer
	 * they cannot change. An actor of a place under several names is always kept, because it has several rows and an older
	 * one can still matter.
	 *
	 * @param day the first day that matters, a SQL date
	 * @return this
	 */
	public ActorRows since(String day) {
		since = day;
		return this;
	}

	/**
	 * Adds the days the actor was active, ascending, as day numbers. Empty when there are none in the scanned range.
	 *
	 * @param name      the column name
	 * @param selection which events make an actor active
	 * @return this
	 */
	public ActorRows days(String name, ActorDays selection) {
		String value;
		if (selection.activity()) {
			value = "arrayFilter(day -> " + IN_RANGE + ", activity_days)";
		} else if (selection.streams() == 0) {
			value = "arrayFilter(day -> " + IN_RANGE + ", days)";
		} else {
			value = "arrayFilter((day, seen) -> " + IN_RANGE + " AND bitAnd(seen, " + selection.streams()
				+ ") != 0, days, day_streams)";
		}
		return column(name, value, "arraySort(groupUniqArrayArray(%s))");
	}

	/**
	 * Adds the actor's first touch of an acquisition dimension, wherever it happened, as a tuple of whether it is known,
	 * whether it had a value, and the value.
	 *
	 * @param name      the column name
	 * @param dimension the acquisition dimension
	 * @return this
	 */
	public ActorRows touch(String name, String dimension) {
		String literal = ClickHouseSql.literal(dimension);
		return column(name, "(toUInt8(has(touched, " + literal + ")), toUInt8(mapContains(touches, " + literal + ")), touches["
			+ literal + "])", "any(%s)");
	}

	/**
	 * Adds whether the actor entered the project before a day, wherever it did.
	 *
	 * @param name  the column name
	 * @param until the exclusive end, a SQL date
	 * @return this
	 */
	public ActorRows entered(String name, String until) {
		return column(name, "toUInt8(first_entry < toUInt16(" + until + "))", "any(%s)");
	}

	/**
	 * Adds how often the actor entered the place, as tuples of a day number and a count.
	 *
	 * @param name the column name
	 * @return this
	 */
	public ActorRows entries(String name) {
		String value = "arrayFilter(entry -> entry.1 >= toUInt16({scanFrom:Date}) AND entry.1 < toUInt16({relationEnd:Date}), "
			+ "arrayZip(entry_days, entry_counts))";
		return column(name, place.names().isEmpty() ? value : "if(" + place.countedEvents() + ", " + value + ", [])",
			"arraySort(groupArrayArray(%s))");
	}

	/**
	 * Adds the instant the actor was first observed, in epoch milliseconds; the largest value when it never was.
	 *
	 * @param name the column name
	 * @return this
	 */
	public ActorRows firstSeen(String name) {
		return column(name, "if(empty(days) OR days[1] >= toUInt16({relationEnd:Date}), " + NEVER
			+ ", toInt64(days[1]) * 86400000 + first_offsets[1])", "min(%s)");
	}

	/**
	 * Adds the last hour of the reported days the actor was observed in, in hours since the epoch; 0 when there is none.
	 * The statement must bind {@code fromDay} and {@code lastDay}.
	 *
	 * @param name the column name
	 * @return this
	 */
	public ActorRows lastHour(String name) {
		String last = "arrayLastIndex(day -> day >= toUInt16({fromDay:Date}) AND day <= toUInt16({lastDay:Date}), days)";
		return column(name, "if(" + last + " = 0, 0, toInt64(days[" + last + "]) * 24 + toUInt8(log2(day_hours[" + last + "])))",
			"max(%s)");
	}

	/**
	 * Adds whether the actor was observed in a range of whole hours, bound as {@code hourFrom} and {@code hourTo} in
	 * hours since the epoch, exclusive at the end.
	 *
	 * @param name the column name
	 * @return this
	 */
	public ActorRows reached(String name) {
		return column(name, "toUInt8(arrayExists((day, seen) -> day >= intDiv({hourFrom:Int64}, 24) AND day * 24 < {hourTo:Int64} "
			+ "AND bitAnd(seen, bitAnd(bitShiftLeft(toUInt64(16777215), greatest(0, least(24, {hourFrom:Int64} - toInt64(day) * 24))), "
			+ "bitShiftRight(toUInt64(16777215), greatest(0, least(24, (toInt64(day) + 1) * 24 - {hourTo:Int64}))))) != 0, "
			+ "days, day_hours))", "max(%s)");
	}

	/**
	 * Adds one fact of each session of the actor that began in a range. The sessions are in the order they started, so
	 * the elements of several facts over the same range belong together.
	 *
	 * @param name  the column name
	 * @param fact  what to add of each session
	 * @param from  the inclusive start, a SQL number of epoch milliseconds
	 * @param until the exclusive end
	 * @return this
	 */
	public ActorRows sessions(String name, SessionFact fact, String from, String until) {
		String began = "start >= " + from + " AND start < least(" + until + ", " + HORIZON + ")";
		String value = stream == null
			? "arrayFilter((value, start) -> " + began + ", " + fact.value() + ", session_starts)"
			: "arrayFilter((value, start, stream) -> " + began + " AND stream = {streamId:String}, " + fact.value()
				+ ", session_starts, session_streams)";
		return column(name, value, "groupArrayArray(%s)");
	}

	/**
	 * Adds the connected time of the sessions that began in a stretch of time and whose start was seen, and leaves out the
	 * actors without such a session.
	 *
	 * @param name  the column
	 * @param from  the inclusive first instant, as a SQL expression
	 * @param until the exclusive last one, clipped to the horizon
	 * @return this
	 */
	public ActorRows sessionTime(String name, String from, String until) {
		String began = "start >= " + from + " AND start < least(" + until + ", " + HORIZON + ") AND bitAnd(flag, 1) = 0"
			+ (stream == null ? "" : " AND stream = {streamId:String}");
		String streamed = stream == null ? "" : ", stream";
		String streams = stream == null ? "" : ", session_streams";
		conditions.add("arrayExists((start, flag" + streamed + ") -> " + began + ", session_starts, session_flags" + streams
			+ ")");
		return column(name, "arraySum((connected, start, end, flag" + streamed + ") -> if(" + began
			+ ", connected - greatest(0, end - " + HORIZON + "), 0), session_connected, session_starts, session_ends, "
			+ "session_flags" + streams + ")", "sum(%s)");
	}

	/**
	 * Adds a fact of every session as it is stored, whenever the session began.
	 *
	 * @param name   the column name, not one of the stored ones: the conditions read those
	 * @param stored the column of {@code actor_history}
	 * @return this
	 */
	public ActorRows allSessions(String name, String stored) {
		return column(name, stored, "groupArrayArray(%s)");
	}

	/**
	 * Adds how long the actor was connected inside a range, in milliseconds.
	 *
	 * @param name  the column name
	 * @param from  the inclusive start, a SQL number of epoch milliseconds
	 * @param until the exclusive end
	 * @return this
	 */
	public ActorRows connected(String name, String from, String until) {
		String inside = "greatest(0, least(end, " + until + ", " + HORIZON + ") - greatest(start, " + from + "))";
		return column(name, "toInt64(" + (stream == null
			? "arraySum((start, end) -> " + inside + ", range_starts, range_ends)"
			: "arraySum((start, end, stream) -> if(stream = {streamId:String}, " + inside
				+ ", 0), range_starts, range_ends, range_streams)") + ")", "sum(%s)");
	}

	/**
	 * Adds whether the actor was connected at any moment of a range.
	 *
	 * @param name  the column name
	 * @param from  the inclusive start, a SQL number of epoch milliseconds
	 * @param until the exclusive end
	 * @return this
	 */
	public ActorRows present(String name, String from, String until) {
		return column(name, "toUInt8(arrayExists((start, end) -> start < least(" + until + ", " + HORIZON + ") AND end > " + from
			+ " AND end > start, range_starts, range_ends))", "max(%s)");
	}

	/**
	 * Adds the instant the actor first connected, in epoch milliseconds; the largest value when it never did.
	 *
	 * @param name the column name
	 * @return this
	 */
	public ActorRows firstConnected(String name) {
		return column(name, "arrayMin(arrayPushBack(arrayFilter((start, end) -> end > start AND start < " + HORIZON
			+ ", range_starts, range_ends), " + NEVER + "))", "min(%s)");
	}

	private ActorRows column(String name, String value, String merge) {
		columns.add(new Column(name, value, merge));
		return this;
	}

	/**
	 * Builds the relation. The conditions apply once to the whole of it, so the subqueries they hold run once.
	 *
	 * @return a query with {@code actor_id} and the columns that were added, at most one row per actor
	 */
	public String sql() {
		boolean merges = !place.names().isEmpty();
		String recentlySeen = since == null || merges ? "" : "last_day >= toUInt16(" + since + ")";
		String stored = ActorPins.newest(merges ? ActorPins.PLACE : "actor_id", "*", "* EXCEPT (revision)",
			" AND " + place.observations(), recentlySeen.isEmpty() ? "" : " AND " + recentlySeen);
		List<String> kept = new ArrayList<>(conditions);
		if (!recentlySeen.isEmpty()) {
			kept.add(recentlySeen);
		}
		if (merges) {
			kept.add("last_day > 0"); // a place that a correction emptied has no first entry or touches to merge
		}
		return "SELECT actor_id, " + columns.stream()
				.map((column) -> (merges ? column.merge().formatted(column.value()) : column.value()) + " AS " + column.name())
				.collect(Collectors.joining(", "))
			+ " FROM (" + stored + ")" + (kept.isEmpty() ? "" : " WHERE " + String.join(" AND ", kept))
			+ (merges ? " GROUP BY actor_id" : "");
	}
}
