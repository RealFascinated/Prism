package cc.fascinated.prism.analytics.query.compiler.actor.daily;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorResults;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.common.time.UtcDays;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds the daily statements: the per-day distinct actor counts and the entries. The actor counts come from one statement
 * that reads each active day once and derives every requested series from each actor's sorted days; the caller joins the
 * day rows and {@link ActorResults} derives stickiness, returning entries and the nulls.
 */
public final class ActorDailySql {

	/** Stands for "no active day before or after", far enough from any real day that no gap is shorter than a window. */
	private static final int NO_NEIGHBOUR_GAP = 1_000_000;

	/** Item series of the per-actor delta list: each item adds its delta to one series at one day. */
	private static final int SERIES_DAILY = 0;
	private static final int SERIES_WEEKLY = 1;
	private static final int SERIES_MONTHLY = 2;
	private static final int SERIES_FIRST = 3;

	/**
	 * Builds the statements a daily plan needs, and only those its metrics read.
	 *
	 * @param plan     the daily plan
	 * @param scan     the day bounds bound to the snapshot
	 * @param settings the read guardrails every statement runs under
	 * @return the statements, named by the rows they return
	 */
	public static List<ActorStatement> statements(ActorPlan plan, ActorScan scan, QuerySettings settings) {
		Set<ActorMetric> metrics = EnumSet.copyOf(plan.metrics());
		boolean daily = anyOf(metrics, ActorMetric.DAU, ActorMetric.STICKINESS, ActorMetric.RETURNING_ACTORS);
		boolean weekly = metrics.contains(ActorMetric.WAU);
		boolean monthly = anyOf(metrics, ActorMetric.MAU, ActorMetric.STICKINESS);
		boolean first = anyOf(metrics, ActorMetric.NEW_ACTORS, ActorMetric.RETURNING_ACTORS);
		List<ActorStatement> statements = new ArrayList<>();
		if (daily || weekly || monthly || first) {
			Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
			// A first day needs the whole history; rolling windows need only the days their longest window reaches back.
			ActorSql.bindReadFrom(parameters, scan, first ? scan.scanFrom()
				: UtcDays.max(scan.scanFrom(), scan.firstDay().minusDays(lookbackDays(weekly, monthly))));
			statements.add(new ActorStatement("actor_days", actorDaysSql(plan, scan, daily, weekly, monthly, first),
				Map.copyOf(parameters), settings));
		}
		Map<String, Object> parameters = ActorSql.parameters(plan, scan);
		if (anyOf(metrics, ActorMetric.NEW_ENTRIES, ActorMetric.RETURNING_ENTRIES)) {
			statements.add(new ActorStatement("entries_total", entriesTotalSql(plan), parameters, settings));
			statements.add(new ActorStatement("entry_first_days", entryFirstDaysSql(plan), parameters, settings));
		}
		return List.copyOf(statements);
	}

	/**
	 * Builds the single statement of an observed plan: one row over the whole window with the earliest and latest
	 * observed millisecond of the actors active inside it. Each actor's first time reads its retained history, so it can
	 * predate the window, while its last time is clipped to the window's end by the statement's read bounds.
	 *
	 * @param plan     the observed plan
	 * @param scan     the day bounds bound to the snapshot
	 * @param settings the read guardrails the statement runs under
	 * @return the statement, named {@code observed}
	 */
	public static ActorStatement observed(ActorPlan plan, ActorScan scan, QuerySettings settings) {
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		ActorSql.bindReadFrom(parameters, scan, scan.scanFrom());
		return new ActorStatement("observed", observedSql(plan), Map.copyOf(parameters), settings);
	}

	/**
	 * Per-day distinct actors from one read of the active days. Each actor's distinct days are sorted once. A rolling
	 * window of {@code w} days covers {@code [day, day + w)} for every active day, so an actor is in the window count of a
	 * day exactly when one of those intervals contains it; merging an actor's overlapping intervals turns that into one
	 * {@code +1} at the start of each run of days less than {@code w} apart and one {@code -1} after its last day plus
	 * {@code w}. The deltas are summed per day and accumulated over the report's days, so the work is proportional to
	 * the actor's runs, not to {@code w} times its days. Deltas before the report fold into its first day and those after
	 * it are dropped. Returning actors are the day's actors that are not on their first day.
	 */
	private static String actorDaysSql(ActorPlan plan, ActorScan scan, boolean daily, boolean weekly, boolean monthly,
		boolean first) {
		long dayCount = ChronoUnit.DAYS.between(scan.firstDay(), scan.lastDay()) + 1;
		List<String> items = new ArrayList<>();
		if (daily) {
			items.add("arrayMap(day -> " + item("day", SERIES_DAILY, 1) + ", days)");
		}
		if (weekly) {
			items.addAll(runItems("week", ActorSql.WEEK_DAYS, SERIES_WEEKLY));
		}
		if (monthly) {
			items.addAll(runItems("month", ActorSql.MONTH_DAYS, SERIES_MONTHLY));
		}
		if (first) {
			items.add("[" + item("days[1]", SERIES_FIRST, 1) + "]");
		}
		List<String> columns = new ArrayList<>();
		columns.add("actor_id");
		columns.add("days");
		columns.add("arrayPushFront(arrayPopBack(days), toInt32(-" + NO_NEIGHBOUR_GAP + ")) AS previous_days");
		columns.add("arrayPushBack(arrayPopFront(days), toInt32(" + NO_NEIGHBOUR_GAP + ")) AS next_days");
		if (weekly) {
			columns.addAll(runColumns("week", ActorSql.WEEK_DAYS));
		}
		if (monthly) {
			columns.addAll(runColumns("month", ActorSql.MONTH_DAYS));
		}
		String select = "SELECT toDate(grid.day) AS day";
		String from = "FROM (SELECT toInt32({fromDay:Date}) + toInt32(number) AS day FROM numbers(" + dayCount + ")) AS grid "
			+ "LEFT JOIN deltas AS delta ON delta.day = grid.day ";
		StringBuilder out = new StringBuilder(select);
		if (daily) {
			out.append(", delta.daily AS dau");
		}
		if (weekly) {
			out.append(", sum(delta.weekly) OVER (ORDER BY grid.day ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) AS wau");
		}
		if (monthly) {
			out.append(", sum(delta.monthly) OVER (ORDER BY grid.day ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) AS mau");
		}
		if (first) {
			out.append(", delta.first_actors AS new_actors");
		}
		if (anyOf(plan.metrics(), ActorMetric.RETURNING_ACTORS)) {
			out.append(", delta.daily - delta.first_actors AS returning_actors");
		}
		return "WITH per_actor AS (SELECT actor_id, arraySort(groupUniqArray(toInt32(day))) AS days FROM ("
			+ ActorSql.activeDays(plan) + ") GROUP BY actor_id), "
			+ "runs AS (SELECT " + String.join(", ", columns) + " FROM per_actor), "
			+ "flat AS (SELECT tupleElement(item, 1) AS item_day, tupleElement(item, 2) AS item_series, "
			+ "tupleElement(item, 3) AS item_delta FROM (SELECT arrayJoin(arrayConcat(" + String.join(", ", items)
			+ ")) AS item FROM runs)), "
			+ "deltas AS (SELECT if(item_series IN (" + SERIES_WEEKLY + ", " + SERIES_MONTHLY
			+ "), greatest(item_day, toInt32({fromDay:Date})), item_day) AS day, "
			+ "sumIf(item_delta, item_series = " + SERIES_DAILY + ") AS daily, "
			+ "sumIf(item_delta, item_series = " + SERIES_WEEKLY + ") AS weekly, "
			+ "sumIf(item_delta, item_series = " + SERIES_MONTHLY + ") AS monthly, "
			+ "sumIf(item_delta, item_series = " + SERIES_FIRST + ") AS first_actors FROM flat "
			+ "WHERE item_day <= toInt32({lastDay:Date}) AND (item_series IN (" + SERIES_WEEKLY + ", " + SERIES_MONTHLY
			+ ") OR item_day >= toInt32({fromDay:Date})) GROUP BY day) "
			+ out + " " + from + "ORDER BY day";
	}

	/**
	 * @return the per-actor columns that find the runs of a window: the days that start a run and the days that end one
	 */
	private static List<String> runColumns(String name, int windowDays) {
		return List.of(
			"arrayFilter((day, previous) -> day - previous >= " + windowDays + ", days, previous_days) AS " + name
				+ "_starts",
			"arrayFilter((day, next) -> next - day >= " + windowDays + ", days, next_days) AS " + name + "_ends");
	}

	/**
	 * @return the delta items of a window: {@code +1} at the start of each run and {@code -1} where its coverage ends
	 */
	private static List<String> runItems(String name, int windowDays, int series) {
		return List.of(
			"arrayMap(day -> " + item("day", series, 1) + ", " + name + "_starts)",
			"arrayMap(day -> " + item("day + " + windowDays, series, -1) + ", " + name + "_ends)");
	}

	private static String item(String day, int series, int delta) {
		return "(toInt32(" + day + "), toUInt8(" + series + "), toInt8(" + delta + "))";
	}

	/**
	 * Reduces each actor active inside the window to its earliest and latest observed millisecond, then takes the earliest
	 * of those firsts and the latest of those lasts. The population is every actor with an observation in the window, so an
	 * empty window gives NULL for both.
	 */
	private static String observedSql(ActorPlan plan) {
		return "SELECT if(count() = 0, NULL, min(actor_first_ms)) AS first_seen_ms, "
			+ "if(count() = 0, NULL, max(actor_last_ms)) AS last_seen_ms FROM ("
			+ "SELECT min(first_ms) AS actor_first_ms, max(last_ms) AS actor_last_ms FROM ("
			+ ActorSql.observedDays(plan) + ") GROUP BY actor_id "
			+ "HAVING countIf(day >= {fromDay:Date} AND day <= {lastDay:Date}) > 0)";
	}

	/** Every first-activity event in the window, per UTC day. */
	private static String entriesTotalSql(ActorPlan plan) {
		return "SELECT toDate(timestamp, 'UTC') AS day, toInt64(count()) AS entries FROM events "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND actor_id != '' "
			+ "AND timestamp >= fromUnixTimestamp64Milli({reportFromMs:Int64}) "
			+ "AND timestamp < fromUnixTimestamp64Milli({reportToMs:Int64}) "
			+ "AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64})"
			+ ActorSql.nameFilter(plan.firstActivityNames(), "event_name")
			+ ActorSql.partitionFilter(plan) + segmentFilter(plan)
			+ " GROUP BY day";
	}

	/**
	 * The day of each actor's first first-activity event inside the scanned history, counted for the days in the window.
	 * Each actor counts once per partition, which the partition filter (when set) has already selected.
	 */
	private static String entryFirstDaysSql(ActorPlan plan) {
		return "SELECT first_day AS day, toInt64(count()) AS new_entries FROM "
			+ "(SELECT toDate(min(timestamp), 'UTC') AS first_day FROM events "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND actor_id != '' "
			+ "AND timestamp >= fromUnixTimestamp64Milli({scanFromMs:Int64}) "
			+ "AND timestamp < fromUnixTimestamp64Milli({reportToMs:Int64}) "
			+ "AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64})"
			+ ActorSql.nameFilter(plan.firstActivityNames(), "event_name")
			+ ActorSql.partitionFilter(plan) + segmentFilter(plan)
			+ " GROUP BY actor_id) "
			+ "WHERE first_day >= {fromDay:Date} AND first_day <= {lastDay:Date} "
			+ "GROUP BY first_day";
	}

	/**
	 * @return the segment predicate as an {@code AND} filter over the events' actor, or an empty string for an unsegmented
	 *         plan, so entries count only the segment's actors as the membership does
	 */
	private static String segmentFilter(ActorPlan plan) {
		return plan.segmentCondition() == null ? "" : " AND (" + plan.segmentCondition() + ")";
	}

	/**
	 * A rolling window of {@code w} days counts an actor active on {@code [day - w + 1, day]}, so the first report day needs
	 * {@code w - 1} days before it: the longest window requested decides.
	 *
	 * @param weekly  whether WAU is requested
	 * @param monthly whether MAU or stickiness is requested
	 * @return the number of days before the first report day the statement must read
	 */
	private static int lookbackDays(boolean weekly, boolean monthly) {
		if (monthly) {
			return ActorSql.MONTH_DAYS - 1;
		}
		if (weekly) {
			return ActorSql.WEEK_DAYS - 1;
		}
		return 0;
	}

	private static boolean anyOf(Collection<ActorMetric> metrics, ActorMetric... candidates) {
		for (ActorMetric candidate : candidates) {
			if (metrics.contains(candidate)) {
				return true;
			}
		}
		return false;
	}
}
