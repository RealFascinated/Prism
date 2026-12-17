package cc.fascinated.prism.analytics.query.compiler.actor;

import com.clickhouse.client.api.query.QuerySettings;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds the daily statements: rolling distinct membership, first observations, returning actors, entries and per-actor
 * extrema. Each statement returns one row per UTC day in the window, or per actor for the extrema; the caller joins
 * the day rows and {@link ActorResults} derives stickiness, returning entries and the nulls.
 */
public final class ActorDailySql {

	/** Length of the monthly rolling window, in days. */
	private static final int MONTH_DAYS = 30;

	/**
	 * Builds the statements a daily plan needs, and only those its metrics read.
	 *
	 * @param plan     the daily plan
	 * @param scan     the day bounds bound to the snapshot
	 * @param settings the read guardrails every statement runs under
	 * @return the statements, named by the rows they return
	 */
	static List<ActorStatement> statements(ActorPlan plan, ActorScan scan, QuerySettings settings) {
		Set<ActorMetric> metrics = EnumSet.copyOf(plan.metrics());
		Map<String, Object> parameters = ActorSql.parameters(plan, scan);
		List<ActorStatement> statements = new ArrayList<>();
		if (anyOf(metrics, ActorMetric.DAU, ActorMetric.WAU, ActorMetric.MAU, ActorMetric.STICKINESS)) {
			statements.add(new ActorStatement("membership", membershipSql(plan, scan), parameters, settings));
		}
		if (metrics.contains(ActorMetric.NEW_ACTORS)) {
			statements.add(new ActorStatement("first_days", firstDaysSql(plan, scan), parameters, settings));
		}
		if (metrics.contains(ActorMetric.RETURNING_ACTORS)) {
			statements.add(new ActorStatement("returning_days", returningDaysSql(plan, scan), parameters, settings));
		}
		if (anyOf(metrics, ActorMetric.NEW_ENTRIES, ActorMetric.RETURNING_ENTRIES)) {
			statements.add(new ActorStatement("entries_total", entriesTotalSql(plan), parameters, settings));
			statements.add(new ActorStatement("entry_first_days", entryFirstDaysSql(plan), parameters, settings));
		}
		if (anyOf(metrics, ActorMetric.FIRST_SEEN, ActorMetric.LAST_SEEN)) {
			statements.add(new ActorStatement("actor_extrema", extremaSql(plan, scan), parameters, settings));
		}
		return List.copyOf(statements);
	}

	/**
	 * Rolling distinct actors per day: an actor active on day {@code t} counts toward DAU at {@code t}, WAU at the six
	 * days after it inclusive and MAU at the 29 days after it inclusive. Expanding each active day over those offsets
	 * gives exact distinct counts without a correlated subquery.
	 */
	private static String membershipSql(ActorPlan plan, ActorScan scan) {
		return "WITH actor_rows AS (" + ActorSql.membership(plan, scan) + ") "
			+ "SELECT target_day AS day, uniqExactIf(actor_id, offset_days = 0) AS dau, "
			+ "uniqExactIf(actor_id, offset_days < 7) AS wau, uniqExact(actor_id) AS mau "
			+ "FROM (SELECT actor_id, offset_days, day + offset_days AS target_day FROM actor_rows "
			+ "ARRAY JOIN range(" + MONTH_DAYS + ") AS offset_days) "
			+ "WHERE target_day >= {fromDay:Date} AND target_day <= {lastDay:Date} "
			+ "GROUP BY target_day ORDER BY target_day";
	}

	/**
	 * The first retained qualifying day of every actor, counted per day inside the window. An actor whose first day is
	 * before the window is not new in it.
	 */
	private static String firstDaysSql(ActorPlan plan, ActorScan scan) {
		return "WITH actor_rows AS (" + ActorSql.membership(plan, scan) + ") "
			+ "SELECT first_day AS day, count() AS new_actors FROM "
			+ "(SELECT actor_id, min(day) AS first_day FROM actor_rows GROUP BY actor_id) "
			+ "WHERE first_day >= {fromDay:Date} AND first_day <= {lastDay:Date} "
			+ "GROUP BY first_day ORDER BY first_day";
	}

	/**
	 * Active actors per day whose first retained qualifying day is earlier than that day. Each (actor, day) row is
	 * distinct, so the count is distinct actors.
	 */
	private static String returningDaysSql(ActorPlan plan, ActorScan scan) {
		return "WITH actor_rows AS (" + ActorSql.membership(plan, scan) + "), "
			+ "firsts AS (SELECT actor_id, min(day) AS first_day FROM actor_rows GROUP BY actor_id) "
			+ "SELECT r.day AS day, count() AS returning_actors FROM actor_rows AS r "
			+ "INNER JOIN firsts AS f ON r.actor_id = f.actor_id "
			+ "WHERE r.day > f.first_day AND r.day >= {fromDay:Date} AND r.day <= {lastDay:Date} "
			+ "GROUP BY r.day ORDER BY r.day";
	}

	/**
	 * The earliest and latest observed epoch millisecond of every actor active inside the window, read through the
	 * range end. One row per actor.
	 */
	private static String extremaSql(ActorPlan plan, ActorScan scan) {
		return "WITH actor_rows AS (" + ActorSql.membership(plan, scan) + ") "
			+ "SELECT actor_id, min(observed_first_ms) AS first_seen_ms, max(observed_last_ms) AS last_seen_ms "
			+ "FROM actor_rows GROUP BY actor_id "
			+ "HAVING countIf(day >= {fromDay:Date} AND day <= {lastDay:Date}) > 0";
	}

	/** Every first-activity event in the window, per UTC day. */
	private static String entriesTotalSql(ActorPlan plan) {
		return "SELECT toDate(timestamp, 'UTC') AS day, count() AS entries FROM events "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND actor_id != '' "
			+ "AND timestamp >= fromUnixTimestamp64Milli({reportFromMs:Int64}) "
			+ "AND timestamp < fromUnixTimestamp64Milli({reportToMs:Int64}) "
			+ "AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64})"
			+ ActorSql.nameFilter(plan.firstActivityNames(), "event_name")
			+ partitionFilter(plan)
			+ " GROUP BY day ORDER BY day";
	}

	/**
	 * The day of each actor's first first-activity event inside the scanned history, counted for the days in the window.
	 * Each actor counts once per partition, which the partition filter (when set) has already selected.
	 */
	private static String entryFirstDaysSql(ActorPlan plan) {
		return "SELECT first_day AS day, count() AS new_entries FROM "
			+ "(SELECT actor_id, toDate(min(timestamp), 'UTC') AS first_day FROM events "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND actor_id != '' "
			+ "AND timestamp >= fromUnixTimestamp64Milli({scanFromMs:Int64}) "
			+ "AND timestamp < fromUnixTimestamp64Milli({reportToMs:Int64}) "
			+ "AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64})"
			+ ActorSql.nameFilter(plan.firstActivityNames(), "event_name")
			+ partitionFilter(plan)
			+ " GROUP BY actor_id) "
			+ "WHERE first_day >= {fromDay:Date} AND first_day <= {lastDay:Date} "
			+ "GROUP BY first_day ORDER BY first_day";
	}

	private static String partitionFilter(ActorPlan plan) {
		if (plan.partitionValue() == null) {
			return "";
		}
		return " AND " + ActorSql.partitionColumn(plan.partitionKey()) + " = {partitionValue:String}";
	}

	private static boolean anyOf(Set<ActorMetric> metrics, ActorMetric... candidates) {
		for (ActorMetric candidate : candidates) {
			if (metrics.contains(candidate)) {
				return true;
			}
		}
		return false;
	}
}
