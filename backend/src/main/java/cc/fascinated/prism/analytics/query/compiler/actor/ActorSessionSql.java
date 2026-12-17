package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import com.clickhouse.client.api.query.QuerySettings;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Builds the session statements. Both read {@code actor_sessions} at the pinned published revision, keep the newest version
 * of each session key, and drop tombstones. Network scope reads actor-scope rows; a partition filter reads that
 * partition's rows, which already hold the per-visit precedence.
 * <p>
 * Totals count starts inside the window and summarise closed lengths. The lifecycle series clips each connected range to
 * each UTC day, and derives online-now and peak from merged start and end deltas, so a session that ends and another that
 * starts at the same millisecond never double count.
 */
public final class ActorSessionSql {

	/** One UTC day in milliseconds. */
	private static final long DAY_MILLIS = 86_400_000L;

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
		String length = plan.sessionMode() == Mode.INACTIVITY
			? "end_ms - start_ms"
			: "arraySum(r -> toInt64(tupleElement(r, 2)) - toInt64(tupleElement(r, 1)), connected_ranges)";
		String sql = "WITH " + versions(plan) + ", "
			+ "sessions AS (SELECT actor_id, stream_id, estimated, incomplete, left_censored, "
			+ "toUInt8(close_reason NOT IN " + UNCLOSED + ") AS closed, "
			+ length + " AS length_ms FROM visible_sessions WHERE left_censored = 0 "
			+ "AND start_ms >= {reportFromMs:Int64} AND start_ms < {reportToMs:Int64}) "
			+ "SELECT count() AS sessions, uniqExact(actor_id) AS starters, "
			+ "if(uniqExact(actor_id) = 0, NULL, count() / uniqExact(actor_id)) AS sessions_per_actor, "
			+ "countIf(closed = 1) AS closed_sessions, "
			+ "countIf(closed = 1 AND estimated = 1) AS estimated_closed_sessions, "
			+ "countIf(incomplete = 1) AS incomplete_sessions, "
			+ "if(countIf(closed = 1) = 0, NULL, avgIf(length_ms, closed = 1)) AS avg_session_ms, "
			+ "if(countIf(closed = 1) = 0, NULL, "
			+ "(quantileExactLowIf(0.5)(length_ms, closed = 1) + quantileExactHighIf(0.5)(length_ms, closed = 1)) / 2) "
			+ "AS median_session_ms, "
			+ "(SELECT count() FROM visible_sessions WHERE left_censored = 1 "
				+ "AND start_ms >= {reportFromMs:Int64} AND start_ms < {reportToMs:Int64}) AS censored_sessions, "
				+ "groupUniqArray(stream_id) AS sources "
			+ "FROM sessions";
		return new ActorStatement("session_totals", sql, Map.copyOf(parameters), settings);
	}

	/**
	 * Builds the activity of one actor at actor scope: the sessions the window starts, their first start and last end, and
	 * their connected and active milliseconds. Left-censored sessions are left out, as the totals leave them out. Active
	 * time is null when no session comes from a stream that reports backend activity, since the value is then unknown
	 * rather than zero. With no sessions every value is null.
	 *
	 * @param plan     the session plan, which names the actor
	 * @param scan     the day bounds and pinned revision
	 * @param settings the read guardrails
	 * @return the statement, with one row
	 */
	public static ActorStatement activity(ActorPlan plan, ActorScan scan, QuerySettings settings) {
		Map<String, Object> parameters = ActorSql.parameters(plan, scan);
		String sql = "WITH " + versions(plan) + ", "
			+ "sessions AS (SELECT stream_id, start_ms, end_ms, "
			+ "arraySum(r -> toInt64(tupleElement(r, 2)) - toInt64(tupleElement(r, 1)), connected_ranges) AS connected_length, "
			+ "arraySum(r -> toInt64(tupleElement(r, 2)) - toInt64(tupleElement(r, 1)), active_ranges) AS active_length "
			+ "FROM visible_sessions WHERE left_censored = 0 "
			+ "AND start_ms >= {reportFromMs:Int64} AND start_ms < {reportToMs:Int64}) "
			+ "SELECT count() AS sessions, "
			+ "if(count() = 0, NULL, min(start_ms)) AS first_seen_ms, "
			+ "if(count() = 0, NULL, max(end_ms)) AS last_seen_ms, "
			+ "if(count() = 0, NULL, sum(connected_length)) AS connected_ms, "
			+ "if(countIf(stream_id IN (" + activityStreamLiterals(plan) + ")) = 0, NULL, sum(active_length)) AS active_ms "
			+ "FROM sessions";
		return new ActorStatement("session_activity", sql, Map.copyOf(parameters), settings);
	}

	/**
	 * Builds the playtime ranking of the plan's scope: one row per actor that started a session in the window, with its
	 * session count, connected milliseconds and active milliseconds. Left-censored sessions are left out, as the totals leave
	 * them out. An actor's active time is null when none of its sessions comes from a stream that reports backend activity.
	 * Rows are ordered by connected time, longest first, then by actor id, so ties keep a stable order.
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
		String sql = "WITH " + versions(plan) + ", "
			+ "sessions AS (SELECT actor_id, stream_id, "
			+ "arraySum(r -> toInt64(tupleElement(r, 2)) - toInt64(tupleElement(r, 1)), connected_ranges) AS connected_length, "
			+ "arraySum(r -> toInt64(tupleElement(r, 2)) - toInt64(tupleElement(r, 1)), active_ranges) AS active_length "
			+ "FROM visible_sessions WHERE left_censored = 0 "
			+ "AND start_ms >= {reportFromMs:Int64} AND start_ms < {reportToMs:Int64}) "
			+ "SELECT actor_id, count() AS sessions, sum(connected_length) AS connected_ms, "
			+ "if(countIf(stream_id IN (" + activityStreamLiterals(plan) + ")) = 0, NULL, sum(active_length)) AS active_ms "
			+ "FROM sessions GROUP BY actor_id ORDER BY connected_ms DESC, actor_id ASC LIMIT {limit:UInt64}";
		return new ActorStatement("playtime_ranking", sql, Map.copyOf(parameters), settings);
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
	 * Active time is null for a day with no session from a stream that reports backend activity, since the value is then
	 * unknown rather than zero. Online now samples the level at each day's start; peak is the highest level inside the day.
	 *
	 * @param plan     the session plan
	 * @param scan     the day bounds and pinned revision
	 * @param settings the read guardrails
	 * @return the statement, with one row per UTC day of the window
	 */
	public static ActorStatement lifecycle(ActorPlan plan, ActorScan scan, QuerySettings settings) {
		Map<String, Object> parameters = ActorSql.parameters(plan, scan);
		String activityStreams = activityStreamLiterals(plan);
		long dayCount = java.time.temporal.ChronoUnit.DAYS.between(scan.firstDay(), scan.lastDay()) + 1;
		String sql = "WITH " + versions(plan) + ", "
			+ "sessions AS (SELECT actor_id, stream_id, connected_ranges, active_ranges FROM visible_sessions "
			+ "WHERE end_ms > {reportFromMs:Int64}), "
			+ "connected AS (SELECT stream_id, toInt64(tupleElement(r, 1)) AS range_start, "
			+ "toInt64(tupleElement(r, 2)) AS range_end FROM sessions ARRAY JOIN connected_ranges AS r), "
			+ "active AS (SELECT toInt64(tupleElement(r, 1)) AS range_start, toInt64(tupleElement(r, 2)) AS range_end "
			+ "FROM sessions ARRAY JOIN active_ranges AS r), "
			+ "activity_connected AS (SELECT range_start, range_end FROM connected "
			+ "WHERE stream_id IN (" + activityStreams + ")), "
			+ dayOverlaps("day_connected", "connected", "sum(overlap_ms)") + ", "
			+ dayOverlaps("day_active", "active", "sum(overlap_ms)") + ", "
			+ dayOverlaps("day_activity", "activity_connected", "count()") + ", "
			+ "points AS (SELECT ts, sum(net) AS net FROM (SELECT range_start AS ts, toInt64(1) AS net FROM connected "
			+ "UNION ALL SELECT range_end AS ts, toInt64(-1) AS net FROM connected) GROUP BY ts), "
			+ "levels AS (SELECT toUInt8(1) AS k, ts, sum(net) OVER (ORDER BY ts ROWS BETWEEN UNBOUNDED PRECEDING "
			+ "AND CURRENT ROW) AS level FROM points), "
			+ "peaks AS (SELECT intDiv(ts - {reportFromMs:Int64}, " + DAY_MILLIS + ") AS day_index, "
			+ "max(level) AS peak FROM levels WHERE ts >= {reportFromMs:Int64} AND ts < {reportToMs:Int64} "
			+ "GROUP BY day_index), "
			+ "days AS (SELECT toUInt8(1) AS k, toInt64(number) AS day_index, "
			+ "toInt64({reportFromMs:Int64}) + toInt64(number) * " + DAY_MILLIS + " AS start_ms "
			+ "FROM numbers(" + dayCount + ")) "
			+ "SELECT d.day_index AS day_index, d.start_ms AS start_ms, ifNull(c.value, 0) AS connected_ms, "
			+ "if(ifNull(v.value, 0) > 0, ifNull(a.value, 0), NULL) AS active_ms, "
			+ "ifNull(l.level, 0) AS ccu, greatest(ifNull(l.level, 0), ifNull(p.peak, 0)) AS pcu "
			+ "FROM days AS d "
			+ "ASOF LEFT JOIN levels AS l ON d.k = l.k AND d.start_ms >= l.ts "
			+ "LEFT JOIN peaks AS p ON p.day_index = d.day_index "
			+ "LEFT JOIN day_connected AS c ON c.day_index = d.day_index "
			+ "LEFT JOIN day_active AS a ON a.day_index = d.day_index "
			+ "LEFT JOIN day_activity AS v ON v.day_index = d.day_index "
			+ "ORDER BY day_index";
		return new ActorStatement("lifecycle", sql, Map.copyOf(parameters), settings);
	}

	/**
	 * Builds the newest version of every session of the plan's scope, read at the pinned revision and not earlier than the
	 * retained start. A version above the pinned revision is not visible, so a publication in flight changes nothing.
	 *
	 * @return the CTEs that select the winning version, then filter its stream and remove tombstones
	 */
	static String versions(ActorPlan plan) {
		return versions(plan, "reportToMs");
	}

	/**
	 * Builds the same versions as {@link #versions(ActorPlan)}, but reads sessions that start before the named parameter,
	 * so a query can look past its reported window for follow-up sessions.
	 *
	 * @param plan           the plan, which carries the scope and stream
	 * @param untilParameter the name of the Int64 parameter holding the exclusive end of the start times, in epoch milliseconds
	 * @return the CTEs that select the winning version, then filter its stream and remove tombstones
	 */
	static String versions(ActorPlan plan, String untilParameter) {
		String scope = plan.partitionValue() == null ? "'actor'" : "'partition'";
		String partition = plan.partitionValue() == null
			? ""
			: " AND partition_key = {partitionValue:String}";
		String stream = plan.streamId() == null
			? ""
			: " AND stream_id = {streamId:String}";
		String actor = plan.actorId() == null
			? ""
			: " AND actor_id = {actorId:String}";
		return "versions AS (SELECT actor_id, stream_id, superseded, estimated, incomplete, left_censored, "
			+ "close_reason, connected_ranges, active_ranges, "
			+ "toUnixTimestamp64Milli(started_at) AS start_ms, toUnixTimestamp64Milli(ended_at) AS end_ms "
			+ "FROM actor_sessions WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String}" + actor + " "
			+ "AND publish_revision <= {revision:UInt64} AND toString(scope) = " + scope + partition
			+ " AND started_at >= fromUnixTimestamp64Milli({scanFromMs:Int64}) "
			+ "AND started_at < fromUnixTimestamp64Milli({" + untilParameter + ":Int64}) "
			+ "ORDER BY publish_revision DESC LIMIT 1 BY actor_id, partition_key, started_at), "
			+ "visible_sessions AS (SELECT * FROM versions WHERE superseded = 0" + stream + ")";
	}

	/**
	 * Builds one CTE that clips ranges to each UTC day of the window and sums the aggregate per day index. A range is
	 * split across midnight by visiting each day it touches.
	 *
	 * @param name      the CTE name
	 * @param source    a CTE with {@code range_start} and {@code range_end} in epoch milliseconds
	 * @param aggregate the aggregate of {@code overlap_ms} per day, or {@code count()} for presence
	 * @return the CTE definition, with a {@code day_index} and {@code value} column
	 */
	private static String dayOverlaps(String name, String source, String aggregate) {
		String origin = "{reportFromMs:Int64}";
		return name + " AS (SELECT day_index, " + aggregate + " AS value FROM ("
			+ "SELECT day_index, greatest(0, least(range_end, " + origin + " + (day_index + 1) * " + DAY_MILLIS
			+ ") - greatest(range_start, " + origin + " + day_index * " + DAY_MILLIS + ")) AS overlap_ms "
			+ "FROM (SELECT range_start, range_end, toInt64(arrayJoin(range(first_index, last_index + 1))) AS day_index "
			+ "FROM (SELECT range_start, range_end, intDiv(greatest(range_start, " + origin + ") - " + origin + ", "
			+ DAY_MILLIS + ") AS first_index, intDiv(least(range_end, {reportToMs:Int64}) - 1 - " + origin + ", "
			+ DAY_MILLIS + ") AS last_index "
			+ "FROM " + source + " WHERE range_end > range_start AND range_end > " + origin
			+ " AND range_start < {reportToMs:Int64}))) GROUP BY day_index)";
	}

}
