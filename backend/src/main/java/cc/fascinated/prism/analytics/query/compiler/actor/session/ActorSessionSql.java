package cc.fascinated.prism.analytics.query.compiler.actor.session;

import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Builds the session statements. Each reads {@code actor_sessions} once at the pinned published revision, keeps the newest
 * version of each session key by a hash aggregation, and drops tombstones. Whole-session active time is the stored
 * {@code active_ms}, which the publisher writes as the total length of the active ranges. Network scope reads actor-scope rows; a partition filter reads that
 * partition's rows, which already hold the per-visit precedence.
 * <p>
 * Inactivity sessions store no connected ranges, so their one connected range is the extent from first to last event.
 * Totals count starts inside the window and summarise closed lengths. The lifecycle series clips each connected range to
 * each UTC day, and derives online-now and peak from merged start and end deltas, so a session that ends and another that
 * starts at the same millisecond never double count.
 */
public final class ActorSessionSql {

	/** The connected length of a session in milliseconds, from its connected ranges. */
	static final String CONNECTED_LENGTH =
		"arraySum(r -> toInt64(tupleElement(r, 2)) - toInt64(tupleElement(r, 1)), connected_ranges)";

	/** The one connected range of an inactivity session, which stores none: from its first to its last event. */
	private static final String INACTIVITY_RANGES =
		"[(toUInt64(toUnixTimestamp64Milli(started_at)), toUInt64(toUnixTimestamp64Milli(ended_at)))]";

	/** Pseudo column of {@link #versions}: the connected length, reduced before the winning version is carried. */
	public static final String CONNECTED_MS = "connected_ms";

	/** Sessions that have not closed yet: their length is not known. */
	private static final String UNCLOSED = "('open', 'pending')";

	/**
	 * Builds the session totals: counts of uncensored starts, exact distinct starters, closed-session lengths (estimated
	 * closes included and counted separately), the left-censored starts left out of those counts, and the stream IDs that
	 * report sessions in the window.
	 * <p>
	 * Lifecycle sessions measure connected time. Inactivity sessions measure the time from their first to last event.
	 * Median of an even count averages the two middle values.
	 * A count of zero closed sessions yields null, not zero.
	 *
	 * @param plan     the session plan
	 * @param scan     the day bounds and pinned revision
	 * @param settings the read guardrails
	 * @return the statement, with one row
	 */
	public static ActorStatement totals(ActorPlan plan, ActorScan scan, QuerySettings settings) {
		Map<String, Object> parameters = ActorSql.parameters(plan, scan);
		String sql = "WITH " + versions(plan, "reportFromMs", "reportToMs",
			List.of("stream_id", "estimated", "incomplete", "left_censored", "close_reason", CONNECTED_MS))
			+ " SELECT toInt64(countIf(uncensored)) AS sessions, toInt64(uniqExactIf(actor_id, uncensored)) AS starters, "
			+ "if(starters = 0, NULL, sessions / starters) AS sessions_per_actor, "
			+ "toInt64(countIf(uncensored AND closed)) AS closed_sessions, "
			+ "toInt64(countIf(uncensored AND closed AND estimated = 1)) AS estimated_closed_sessions, "
			+ "toInt64(countIf(uncensored AND incomplete = 1)) AS incomplete_sessions, "
			+ "if(closed_sessions = 0, NULL, avgIf(length_ms, uncensored AND closed)) AS avg_session_ms, "
			+ "if(closed_sessions = 0, NULL, (quantileExactLowIf(0.5)(length_ms, uncensored AND closed) "
			+ "+ quantileExactHighIf(0.5)(length_ms, uncensored AND closed)) / 2) AS median_session_ms, "
			+ "toInt64(countIf(NOT uncensored)) AS censored_sessions, "
			+ "groupUniqArrayIf(stream_id, uncensored) AS sources "
			+ "FROM (SELECT actor_id, stream_id, estimated, incomplete, left_censored = 0 AS uncensored, "
			+ "close_reason NOT IN " + UNCLOSED + " AS closed, connected_ms AS length_ms FROM visible_sessions)";
		return new ActorStatement("session_totals", sql, Map.copyOf(parameters), settings);
	}

	/**
	 * Builds the activity of one actor at actor scope as of an instant: the sessions that started by then, their first
	 * start and last end, and their connected and active milliseconds. A session still running at the instant is cut there,
	 * so nothing after it is counted. Left-censored sessions are left out, as the totals leave them out. Active time is
	 * null when no session comes from a stream that reports backend activity and none has active time, since the value is
	 * then unknown rather than zero. With no sessions every value is null.
	 *
	 * @param plan     the session plan, which names the actor
	 * @param scan     the day bounds and pinned revision
	 * @param asOf     the instant the activity is read at; later starts, and the part of a session after it, are left out
	 * @param settings the read guardrails
	 * @return the statement, with one row
	 */
	public static ActorStatement activity(ActorPlan plan, ActorScan scan, Instant asOf, QuerySettings settings) {
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		parameters.put("asOfMs", asOf.toEpochMilli());
		parameters.put("asOfEndMs", asOf.toEpochMilli() + 1);
		String clipped = "arraySum(r -> greatest(toInt64(0), least(toInt64(tupleElement(r, 2)), {asOfMs:Int64}) "
			+ "- toInt64(tupleElement(r, 1))), %s)";
		String sql = "WITH " + versions(plan, "reportFromMs", "asOfEndMs",
			List.of("stream_id", "left_censored", clipped.formatted("connected_ranges") + " AS " + CONNECTED_MS,
				"if(toUnixTimestamp64Milli(ended_at) > {asOfMs:Int64}, " + clipped.formatted("active_ranges")
					+ ", toInt64(active_ms)) AS active_ms"))
			+ " SELECT toInt64(count()) AS sessions, "
			+ "if(count() = 0, NULL, min(start_ms)) AS first_seen_ms, "
			+ "if(count() = 0, NULL, max(least(end_ms, {asOfMs:Int64}))) AS last_seen_ms, "
			+ "if(count() = 0, NULL, sum(connected_ms)) AS connected_ms, "
			+ activeTime(plan) + " AS active_ms "
			+ "FROM visible_sessions WHERE left_censored = 0";
		return new ActorStatement("session_activity", sql, Map.copyOf(parameters), settings);
	}

	/**
	 * Builds the playtime ranking of the plan's scope: one row per actor that started a session in the window, with its
	 * session count, connected milliseconds and active milliseconds. Left-censored sessions are left out, as the totals leave
	 * them out. An actor's active time is null when none of its sessions comes from a stream that reports backend activity
	 * and it has no active time. Rows are ordered by connected time, longest first, then by actor id, so ties keep a stable
	 * order.
	 *
	 * @param plan     the plan, which carries the scope and the window
	 * @param scan     the day bounds and pinned revision
	 * @param limit    the most rows to return
	 * @param settings the read guardrails
	 * @return the statement, with at most {@code limit} rows
	 */
	public static ActorStatement ranking(ActorPlan plan, ActorScan scan, int limit, QuerySettings settings) {
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		parameters.put("limit", limit);
		String sql = "WITH " + versions(plan, "reportFromMs", "reportToMs",
			List.of("stream_id", "left_censored", CONNECTED_MS, "active_ms"))
			+ " SELECT actor_id, toInt64(count()) AS sessions, sum(connected_ms) AS connected_ms, "
			+ activeTime(plan) + " AS active_ms "
			+ "FROM visible_sessions WHERE left_censored = 0 "
			+ "GROUP BY actor_id ORDER BY connected_ms DESC, actor_id ASC LIMIT {limit:UInt64}";
		return new ActorStatement("playtime_ranking", sql, Map.copyOf(parameters), settings);
	}

	/**
	 * @return the summed stored active time, or null when no session comes from an activity stream and the sum is zero,
	 *         since the time is then unknown rather than zero; active time that is present is never hidden
	 */
	private static String activeTime(ActorPlan plan) {
		return "if(countIf(stream_id IN (" + activityStreamLiterals(plan) + ")) = 0 AND sum(active_ms) = 0, NULL, "
			+ "toInt64(sum(active_ms)))";
	}

	/**
	 * @return the streams that report backend activity as SQL literals, or {@code 0} when there are none so the list is
	 *         never empty
	 */
	private static String activityStreamLiterals(ActorPlan plan) {
		return plan.activityStreamIds().isEmpty()
			? "0"
			: plan.activityStreamIds().stream().map(ClickHouseSql::literal).collect(Collectors.joining(", "));
	}

	/**
	 * Builds the per-day lifecycle series over the plan's window. Connected and active milliseconds are clipped to each day.
	 * Active time is null for a day with no session from a stream that reports backend activity and no active time, since
	 * the value is then unknown rather than zero. Online now is the level at each day's start; peak is the highest level
	 * inside the day.
	 * <p>
	 * The sessions are read once instead of once per fact. Every fact becomes a tagged row: tag 0 is a range's clipped
	 * overlap with one day, tag 1 is a range's start (+1) or end (-1) point, and tag 2 is a day start. One aggregation per
	 * tag and key feeds one running sum over the time-ordered rows, which gives the level at every point and at every day
	 * start. A day start sorts after the points of the same instant, so a session ending exactly then no longer counts and
	 * one beginning then already does.
	 *
	 * @param plan     the session plan
	 * @param scan     the day bounds and pinned revision
	 * @param settings the read guardrails
	 * @return the statement, with one row per UTC day of the window
	 */
	public static ActorStatement lifecycle(ActorPlan plan, ActorScan scan, QuerySettings settings) {
		Map<String, Object> parameters = ActorSql.parameters(plan, scan);
		String origin = "{reportFromMs:Int64}";
		String reportTo = "{reportToMs:Int64}";
		long dayCount = ChronoUnit.DAYS.between(scan.firstDay(), scan.lastDay()) + 1;
		String day = String.valueOf(ActorSql.DAY_MILLIS);
		String overlap = "greatest(toInt64(0), least(range_end, " + origin + " + (toInt64(day_index) + 1) * " + day
			+ ") - greatest(range_start, " + origin + " + toInt64(day_index) * " + day + "))";
		String sql = "WITH " + versions(plan, "scanFromMs", "reportToMs",
			List.of("stream_id", "connected_ranges", "active_ranges")) + ", "
			+ "segments AS (SELECT segment.1 AS kind, segment.2 AS range_start, segment.3 AS range_end, "
			+ "segment.4 AS is_activity FROM (SELECT arrayJoin(arrayConcat("
			+ "arrayMap(sessionRange -> (toUInt8(0), toInt64(tupleElement(sessionRange, 1)), "
			+ "toInt64(tupleElement(sessionRange, 2)), toUInt8(stream_id IN (" + activityStreamLiterals(plan) + "))), "
			+ "connected_ranges), "
			+ "arrayMap(sessionRange -> (toUInt8(1), toInt64(tupleElement(sessionRange, 1)), "
			+ "toInt64(tupleElement(sessionRange, 2)), toUInt8(0)), active_ranges))) AS segment "
			+ "FROM visible_sessions WHERE end_ms > " + origin + ")), "
			+ "expanded AS (SELECT entry.1 AS tag, entry.2 AS key, entry.3 AS connected_ms, entry.4 AS active_ms, "
			+ "entry.5 AS activity_ranges, entry.6 AS net FROM (SELECT arrayJoin(arrayConcat("
			+ "arrayMap(day_index -> (toUInt8(0), toInt64(day_index), "
			+ "if(kind = 0, " + overlap + ", toInt64(0)), if(kind = 1, " + overlap + ", toInt64(0)), "
			+ "toInt64(kind = 0 AND is_activity = 1), toInt64(0)), "
			+ "range(if(in_window, first_index, 0), if(in_window, last_index + 1, 0))), "
			+ "if(kind = 0, [(toUInt8(1), range_start, toInt64(0), toInt64(0), toInt64(0), toInt64(1)), "
			+ "(toUInt8(1), range_end, toInt64(0), toInt64(0), toInt64(0), toInt64(-1))], "
			+ "CAST([], 'Array(Tuple(UInt8, Int64, Int64, Int64, Int64, Int64))')))) AS entry "
			+ "FROM (SELECT kind, is_activity, range_start, range_end, "
			+ "range_end > range_start AND range_end > " + origin + " AND range_start < " + reportTo + " AS in_window, "
			+ "intDiv(greatest(range_start, " + origin + ") - " + origin + ", " + day + ") AS first_index, "
			+ "intDiv(least(range_end, " + reportTo + ") - 1 - " + origin + ", " + day + ") AS last_index "
			+ "FROM segments))), "
			+ "timeline AS (SELECT tag, key, sum(connected_ms) AS connected_ms, sum(active_ms) AS active_ms, "
			+ "sum(activity_ranges) AS activity_ranges, sum(net) AS net FROM (SELECT * FROM expanded UNION ALL "
			+ "SELECT toUInt8(2), toInt64(" + origin + ") + toInt64(number) * " + day + ", toInt64(0), toInt64(0), "
			+ "toInt64(0), toInt64(0) FROM numbers(" + dayCount + ")) GROUP BY tag, key), "
			+ "leveled AS (SELECT tag, key, connected_ms, active_ms, activity_ranges, "
			+ "sum(net) OVER (ORDER BY if(tag = 0, 0, 1), key, tag ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW) "
			+ "AS level FROM timeline), "
			+ "per_day AS (SELECT if(tag = 0, key, intDiv(key - " + origin + ", " + day + ")) AS day_index, "
			+ "sumIf(connected_ms, tag = 0) AS connected_ms, sumIf(active_ms, tag = 0) AS active_ms, "
			+ "sumIf(activity_ranges, tag = 0) AS activity_ranges, sumIf(level, tag = 2) AS ccu, "
			+ "maxIf(level, tag = 1 AND key >= " + origin + " AND key < " + reportTo + ") AS peak, "
			+ "countIf(tag = 2) AS is_day FROM leveled GROUP BY day_index HAVING is_day > 0) "
			+ "SELECT day_index, toInt64(" + origin + ") + day_index * " + day + " AS start_ms, connected_ms, "
			+ "if(activity_ranges > 0 OR active_ms > 0, active_ms, NULL) AS active_ms, ccu, greatest(ccu, peak) AS pcu "
			+ "FROM per_day ORDER BY day_index ASC";
		return new ActorStatement("lifecycle", sql, Map.copyOf(parameters), settings);
	}

	/**
	 * Builds {@code visible_sessions}: one row per visible session that starts in a range of the parameters, with
	 * {@code actor_id}, {@code start_ms}, {@code end_ms} and the requested columns. For an inactivity plan the stored
	 * connected ranges are empty, so {@code connected_ranges} is the one range from the first to the last event.
	 *
	 * @param plan          the plan, which carries the scope, stream, actor and session mode
	 * @param fromParameter the Int64 parameter holding the inclusive first start, in epoch milliseconds
	 * @param untilParameter the Int64 parameter holding the exclusive end of the starts, in epoch milliseconds
	 * @param columns       the {@code actor_sessions} columns to carry
	 * @return the CTE definition, to join into a {@code WITH} list
	 */
	public static String versions(ActorPlan plan, String fromParameter, String untilParameter, List<String> columns) {
		boolean inactivity = plan.sessionMode() == Mode.INACTIVITY;
		List<String> stored = new ArrayList<>();
		for (String column : columns) {
			if (column.equals(CONNECTED_MS)) {
				stored.add(CONNECTED_LENGTH + " AS " + CONNECTED_MS);
			} else if (!column.equals("connected_ranges")) {
				stored.add(column);
			} else if (!inactivity) {
				stored.add(column);
			}
		}
		if (inactivity) {
			stored.replaceAll((column) -> column.replace("connected_ranges", INACTIVITY_RANGES));
		}
		stored.add("ended_at");
		if (plan.streamId() != null && !stored.contains("stream_id")) {
			stored.add("stream_id");
		}
		String scope = plan.partitionValue() == null ? "actor" : "partition";
		String extraFilter = (plan.partitionValue() == null ? "" : " AND partition_key = {partitionValue:String}")
			+ (plan.actorId() == null ? "" : " AND actor_id = {actorId:String}");
		StringBuilder select = new StringBuilder("actor_id, toUnixTimestamp64Milli(started_at) AS start_ms, "
			+ "toUnixTimestamp64Milli(ended_at) AS end_ms");
		for (String column : columns) {
			if (!(inactivity && column.equals("connected_ranges"))) {
				select.append(", ").append(ActorSessionVersions.alias(column));
			}
		}
		if (inactivity && columns.contains("connected_ranges")) {
			select.append(", [(toUInt64(start_ms), toUInt64(end_ms))] AS connected_ranges");
		}
		String stream = plan.streamId() == null ? "" : " WHERE stream_id = {streamId:String}";
		return ActorSessionVersions.visible("winners", scope, extraFilter, fromParameter, untilParameter, stored) + ", "
			+ "visible_sessions AS (SELECT " + select + " FROM winners" + stream + ")";
	}
}
