package cc.fascinated.prism.analytics.query.compiler.actor.daily;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.source.ActorRows;
import cc.fascinated.prism.common.time.UtcDays;
import com.clickhouse.client.api.query.QuerySettings;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds the daily statements. They count the active days and entries of every actor by day; what follows from those counts,
 * such as the rolling windows, is worked out by the caller.
 */
public final class ActorDailySql {

	/** How many items one day has: a gap of up to {@link ActorSql#MONTH_DAYS} days, or {@link #FIRST_DAY}. */
	public static final int DAY_STRIDE = 32;

	/** The item of an actor's first active day, next to the one for the gap that follows the day. */
	public static final int FIRST_DAY = 31;

	/**
	 * Builds the statements a daily plan needs, and only those its metrics read.
	 *
	 * @param plan     the daily plan
	 * @param scan     the day bounds bound to the snapshot
	 * @param settings the read guardrails every statement runs under
	 * @return the statements: {@code active_days} and {@code entries}
	 */
	public static List<ActorStatement> statements(ActorPlan plan, ActorScan scan, QuerySettings settings) {
		Set<ActorMetric> metrics = EnumSet.copyOf(plan.metrics());
		boolean entries = metrics.contains(ActorMetric.NEW_ENTRIES) || metrics.contains(ActorMetric.RETURNING_ENTRIES);
		List<ActorStatement> statements = new ArrayList<>();
		if (!entries || metrics.stream().anyMatch((metric) -> metric != ActorMetric.NEW_ENTRIES
			&& metric != ActorMetric.RETURNING_ENTRIES)) {
			statements.add(new ActorStatement("active_days", activeDaysSql(plan), ActorSql.parameters(plan, scan), settings));
		}
		if (entries) {
			statements.add(new ActorStatement("entries", entriesSql(plan), ActorSql.parameters(plan, scan), settings));
		}
		return List.copyOf(statements);
	}

	/**
	 * Tells how far apart two active days have to be for the plan's windows to tell them from any longer gap.
	 *
	 * @param plan the daily plan
	 * @return the longest rolling window the plan reports, in days
	 */
	public static int longestWindow(ActorPlan plan) {
		if (plan.metrics().contains(ActorMetric.MAU) || plan.metrics().contains(ActorMetric.STICKINESS)) {
			return ActorSql.MONTH_DAYS;
		}
		return plan.metrics().contains(ActorMetric.WAU) ? ActorSql.WEEK_DAYS : 1;
	}

	/**
	 * Counts the active days of all actors by the day and the days until the actor's next one, up to the longest window. An
	 * actor is in a rolling window ending on some day exactly when its last active day until then is inside it, and that day
	 * is the only one whose gap reaches past the end, so these counts give every window without looking at an actor twice.
	 */
	private static String activeDaysSql(ActorPlan plan) {
		String items = "arrayMap((day, next_day) -> toInt64(day) * " + DAY_STRIDE + " + least(next_day - day, " + longestWindow(plan)
			+ "), days, arrayPushBack(arrayPopFront(days), 65535))";
		if (plan.metrics().contains(ActorMetric.NEW_ACTORS) || plan.metrics().contains(ActorMetric.RETURNING_ACTORS)) {
			items = "arrayPushBack(" + items + ", toInt64(days[1]) * " + DAY_STRIDE + " + " + FIRST_DAY + ")";
		}
		return "SELECT item, count() AS actors FROM (SELECT arrayJoin(" + items + ") AS item FROM ("
			+ new ActorRows(plan.place(), null).since("{fromDay:Date} - " + longestWindow(plan))
				.where(plan.segmentCondition()).days("days", plan.activeDays()).sql()
			+ ") WHERE notEmpty(days)) GROUP BY item";
	}

	/**
	 * Sums the entries by day, and counts the actors whose first one is on it. Each actor counts once per partition, which the
	 * place has already selected.
	 */
	private static String entriesSql(ActorPlan plan) {
		return "SELECT entry.1 AS day, sum(entry.2) AS entries, sum(is_first) AS new_entries FROM ("
			+ new ActorRows(plan.place(), null).since("{fromDay:Date}").where(plan.segmentCondition()).entries("actor_entries").sql()
			+ ") ARRAY JOIN actor_entries AS entry, arrayMap(position -> position = 1, arrayEnumerate(actor_entries)) AS is_first "
			+ "WHERE day >= toUInt16({fromDay:Date}) AND day <= toUInt16({lastDay:Date}) GROUP BY day";
	}

	/**
	 * Builds the first statement of an observed plan: when the actors active inside the window were first and last observed,
	 * as exactly as the stored rows tell. An actor's first time can predate the window, its last cannot follow it.
	 * <p>
	 * Without a stream that is the first instant and the last hour. A stream is only stored per day, so it gives the first and
	 * the last day.
	 *
	 * @param plan     the observed plan
	 * @param scan     the day bounds bound to the snapshot
	 * @param settings the read guardrails the statement runs under
	 * @return the statement, one row with {@code actors}, {@code first} and {@code last}
	 */
	public static ActorStatement observed(ActorPlan plan, ActorScan scan, QuerySettings settings) {
		ActorRows rows = new ActorRows(plan.place(), null).since("{fromDay:Date}").where(plan.segmentCondition());
		String sql = plan.streamId() == null
			? "SELECT count() AS actors, min(first_ms) AS first, max(last_hour) AS last FROM ("
				+ rows.firstSeen("first_ms").lastHour("last_hour").sql() + ") WHERE last_hour != 0"
			: "SELECT count() AS actors, toInt64(min(days[1])) AS first, toInt64(max(days[-1])) AS last FROM ("
				+ rows.days("days", plan.activeDays()).sql() + ") WHERE days[-1] >= toUInt16({fromDay:Date})";
		return new ActorStatement("observed", sql, ActorSql.parameters(plan, scan), settings);
	}

	/**
	 * Builds the second statement of an observed plan, which finds the exact instants in the events of the hour or days that
	 * hold them.
	 *
	 * @param plan     the observed plan
	 * @param scan     the day bounds bound to the snapshot
	 * @param first    what the first statement returned as {@code first}
	 * @param last     what it returned as {@code last}
	 * @param settings the read guardrails the statement runs under
	 * @return the statement, one row with {@code last_seen_ms} and, for a stream, {@code first_seen_ms}
	 */
	public static ActorStatement observedInstants(ActorPlan plan, ActorScan scan, long first, long last,
		QuerySettings settings) {
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		boolean hourly = plan.streamId() == null;
		long lastLength = hourly ? UtcDays.HOUR_MILLIS : UtcDays.DAY_MILLIS;
		parameters.put("lastFromMs", last * lastLength);
		parameters.put("lastUntilMs", (last + 1) * lastLength);
		String seen = " FROM " + ActorSql.EVENTS + ActorSql.nameFilter(plan.qualifyingNames()) + ActorSql.partitionFilter(plan)
			+ (plan.segmentCondition() == null ? "" : " AND (" + plan.segmentCondition() + ")");
		String lastSeen = "SELECT toUnixTimestamp64Milli(max(timestamp)) AS last_seen_ms" + seen + ActorSql.between("{lastFromMs:Int64}", "{lastUntilMs:Int64}");
		if (hourly) {
			return new ActorStatement("observed_instants", lastSeen, Map.copyOf(parameters), settings);
		}
		parameters.put("firstDay", first);
		parameters.put("firstFromMs", first * UtcDays.DAY_MILLIS);
		parameters.put("firstUntilMs", (first + 1) * UtcDays.DAY_MILLIS);
		String actors = "SELECT actor_id FROM ("
			+ new ActorRows(plan.place(), null).since("{fromDay:Date}").days("days", plan.activeDays()).sql()
			+ ") WHERE days[1] = {firstDay:Int64} AND days[-1] >= toUInt16({fromDay:Date})";
		return new ActorStatement("observed_instants", "SELECT first_seen_ms, last_seen_ms FROM ("
			+ "SELECT toUnixTimestamp64Milli(min(timestamp)) AS first_seen_ms" + seen + ActorSql.between("{firstFromMs:Int64}", "{firstUntilMs:Int64}")
			+ " AND actor_id IN (" + actors + ")) AS earliest CROSS JOIN (" + lastSeen + ") AS latest", Map.copyOf(parameters), settings);
	}
}
