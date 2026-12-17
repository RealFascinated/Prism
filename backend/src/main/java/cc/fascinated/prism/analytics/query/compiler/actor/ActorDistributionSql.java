package cc.fascinated.prism.analytics.query.compiler.actor;

import com.clickhouse.client.api.query.QuerySettings;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the distribution statements. Each reads the sessions of the plan's scope at the pinned revision, exactly as the
 * session statements do, and returns counts that the caller shapes. Durations are connected time: the sum of a session's
 * connected ranges, so disconnected grace never counts.
 * <p>
 * First sessions are the first session per actor that starts inside the window. A first session is settled when it is
 * complete, closed and not left-censored; the others are counted as censored or pending. The follow-up of a settled first
 * session runs for {@link #FOLLOW_UP_DAYS} days from its end and is mature once that span is inside the watermark.
 */
public final class ActorDistributionSql {

	/** Days after a first session ends that its follow-up is watched for a second session. */
	public static final long FOLLOW_UP_DAYS = 7L;

	/** One UTC day in milliseconds. */
	private static final long DAY_MILLIS = 86_400_000L;

	/** One UTC hour in milliseconds, the unit of the activity grid. */
	private static final long HOUR_MILLIS = 3_600_000L;

	/** Columns of the first session per actor, with its settled flag. Ties on start time go to the lower stream. */
	private static final String FIRST_SESSIONS = "first_sessions AS (SELECT actor_id, start_ms, end_ms, close_reason, "
		+ "incomplete, estimated, left_censored, connected_ms FROM (SELECT actor_id, stream_id, start_ms, end_ms, "
		+ "close_reason, incomplete, estimated, left_censored, "
		+ "arraySum(r -> toInt64(tupleElement(r, 2)) - toInt64(tupleElement(r, 1)), connected_ranges) AS connected_ms "
		+ "FROM visible_sessions WHERE start_ms >= {reportFromMs:Int64} AND start_ms < {reportToMs:Int64}) "
		+ "ORDER BY actor_id, start_ms, stream_id LIMIT 1 BY actor_id)";

	/** The first sessions with the settled flag: complete, closed and not left-censored. */
	private static final String SETTLED_FLAGS = "settled_flags AS (SELECT *, toUInt8(left_censored = 0 AND incomplete = 0 "
		+ "AND close_reason NOT IN ('open', 'pending')) AS is_settled FROM first_sessions)";

	/** Each session of the window, with its connected ranges as one row per range. */
	private static final String RANGES = "sessions_in_window AS (SELECT actor_id, connected_ranges FROM visible_sessions "
		+ "WHERE end_ms > {reportFromMs:Int64} AND start_ms < {reportToMs:Int64}), "
		+ "ranges AS (SELECT actor_id, toInt64(tupleElement(r, 1)) AS range_start, toInt64(tupleElement(r, 2)) AS range_end "
		+ "FROM sessions_in_window ARRAY JOIN connected_ranges AS r)";

	private ActorDistributionSql() {
	}

	/**
	 * Builds the statement of one distribution for a bound plan. The statement returns one row for the duration measures
	 * and one row per weekday and hour for the activity grid.
	 *
	 * @param measure   the distribution to compute
	 * @param eventName the event an event measure counts; {@code null} for the session measures
	 * @param plan      the plan, which carries the kind, stream and partition
	 * @param scan      the day bounds and the pinned revision
	 * @param coverage  the snapshot coverage, which gives the first day of retained history
	 * @param settings  the read guardrails
	 * @return the statement
	 */
	public static ActorStatement statement(ActorDistributionMeasure measure, String eventName, ActorPlan plan,
		ActorScan scan, ActorCoverage coverage, QuerySettings settings) {
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		parameters.put("followToMs", ActorSql.dayStartMillis(scan.lastDay().plusDays(1)) + FOLLOW_UP_DAYS * DAY_MILLIS);
		parameters.put("historyFromMs", ActorSql.dayStartMillis(coverage.historyFromDay()));
		String versions = ActorSessionSql.versions(plan, "followToMs");
		String sql = switch (measure) {
			case FIRST_SESSION_MS_BUCKETS -> firstSessionBuckets(versions, measure.edges());
			case EARLY_DROPOFF -> earlyDropoff(versions);
			case SECOND_SESSION_GAP_MS -> secondSessionGap(versions, measure.edges());
			case PLAYTIME_MS_BUCKETS -> playtimeBuckets(versions, measure.edges());
			case ACTIVITY_GRID -> activityGrid(versions, scan);
			case EVENT_COUNT_PER_ACTOR_BUCKETS -> eventCountBuckets(plan, eventName, measure.edges());
			case EVENT_STREAK_DAYS_BUCKETS -> eventStreakBuckets(plan, eventName, measure.edges());
		};
		return new ActorStatement("distribution_" + measure.wireName(), sql, Map.copyOf(parameters), settings);
	}

	/**
	 * @return the first-session connected-length buckets, with the censored, pending and estimated counts
	 */
	private static String firstSessionBuckets(String versions, List<Long> edges) {
		return "WITH " + versions + ", " + FIRST_SESSIONS + ", " + SETTLED_FLAGS + " "
			+ "SELECT countIf(left_censored = 1) AS censored, countIf(is_settled = 0 AND left_censored = 0) AS pending, "
			+ "countIf(is_settled = 1) AS eligible, countIf(is_settled = 1 AND estimated = 1) AS estimated"
			+ bucketColumns(edges, "is_settled = 1", "connected_ms")
			+ " FROM settled_flags";
	}

	/**
	 * @return the early drop-off count: settled first sessions whose connected length is under the drop-off threshold
	 */
	private static String earlyDropoff(String versions) {
		return "WITH " + versions + ", " + FIRST_SESSIONS + ", " + SETTLED_FLAGS + " "
			+ "SELECT countIf(left_censored = 1) AS censored, countIf(is_settled = 0 AND left_censored = 0) AS pending, "
			+ "countIf(is_settled = 1) AS eligible, countIf(is_settled = 1 AND estimated = 1) AS estimated, "
			+ "countIf(is_settled = 1 AND connected_ms < " + RetentionMatrixSql.DROPPED_OFF_MILLIS + ") AS dropped "
			+ "FROM settled_flags";
	}

	/**
	 * @return the gap from each settled first session's end to the actor's next session start, bucketed. Only mature
	 *         first sessions are in the buckets; the rest are pending, and mature ones with no next start are no second.
	 */
	private static String secondSessionGap(String versions, List<Long> edges) {
		String followUpSpan = String.valueOf(FOLLOW_UP_DAYS * DAY_MILLIS);
		String sql = "WITH " + versions + ", " + FIRST_SESSIONS + ", " + SETTLED_FLAGS + ", "
			+ "settled_firsts AS (SELECT actor_id, end_ms FROM settled_flags WHERE is_settled = 1), "
			+ "session_starts AS (SELECT actor_id, groupArray(start_ms) AS starts FROM visible_sessions "
			+ "WHERE start_ms >= {reportFromMs:Int64} GROUP BY actor_id), "
			+ "follow_ups AS (SELECT f.end_ms AS end_ms, f.end_ms + " + followUpSpan + " <= {receiptMs:Int64} AS mature, "
			+ "arrayFilter(x -> x >= f.end_ms AND x <= f.end_ms + " + followUpSpan + ", s.starts) AS next_starts "
			+ "FROM settled_firsts AS f LEFT JOIN session_starts AS s ON s.actor_id = f.actor_id), "
			+ "gaps AS (SELECT mature, length(next_starts) > 0 AS has_next, arrayMin(next_starts) - end_ms AS gap_ms "
			+ "FROM follow_ups) "
			+ "SELECT countIf(mature) AS eligible, countIf(NOT mature) AS pending, "
			+ "countIf(mature AND NOT has_next) AS no_second, "
			+ "(SELECT countIf(left_censored = 1) FROM first_sessions) AS censored";
		return sql + bucketColumns(edges, "mature AND has_next", "gap_ms") + " FROM gaps";
	}

	/**
	 * @return the playtime buckets: each actor's connected time inside the window, summed across its sessions before it is
	 *         bucketed. Only actors with some time in the window count.
	 */
	private static String playtimeBuckets(String versions, List<Long> edges) {
		return "WITH " + versions + ", " + RANGES + ", "
			+ "playtime AS (SELECT actor_id, sum(greatest(toInt64(0), least(range_end, {reportToMs:Int64}) "
			+ "- greatest(range_start, {reportFromMs:Int64}))) AS playtime_ms FROM ranges "
			+ "GROUP BY actor_id HAVING playtime_ms > 0) "
			+ "SELECT count() AS eligible"
			+ bucketColumns(edges, "", "playtime_ms")
			+ " FROM playtime";
	}

	/**
	 * @return one row per weekday and hour of the window's observed hours: the hours observed, and the actor-hours active in
	 *         them. A ranged session is split at UTC hour boundaries, and an hour counts once per actor. An hour is observed
	 *         only when it lies after the retained history and ends at or before the watermark.
	 */
	private static String activityGrid(String versions, ActorScan scan) {
		long hourCount = (ChronoUnit.DAYS.between(scan.firstDay(), scan.lastDay()) + 1) * 24;
		return "WITH " + versions + ", " + RANGES + ", "
			+ "clipped_hours AS (SELECT actor_id, intDiv(greatest(range_start, {reportFromMs:Int64}) - {reportFromMs:Int64}, "
			+ HOUR_MILLIS + ") AS first_hour, intDiv(least(range_end, {reportToMs:Int64}) - 1 - {reportFromMs:Int64}, "
			+ HOUR_MILLIS + ") AS last_hour FROM ranges WHERE range_end > range_start AND range_end > {reportFromMs:Int64} "
			+ "AND range_start < {reportToMs:Int64}), "
			+ "active_hours AS (SELECT actor_id, hour_index FROM (SELECT actor_id, "
			+ "arrayJoin(range(first_hour, last_hour + 1)) AS hour_index FROM clipped_hours) GROUP BY actor_id, hour_index), "
			+ "slot_actors AS (SELECT hour_index, count() AS actors FROM active_hours GROUP BY hour_index), "
			+ "observed_slots AS (SELECT toInt64(number) AS hour_index FROM numbers(" + hourCount + ") "
			+ "WHERE {reportFromMs:Int64} + toInt64(number) * " + HOUR_MILLIS + " >= {historyFromMs:Int64} "
			+ "AND {reportFromMs:Int64} + (toInt64(number) + 1) * " + HOUR_MILLIS + " <= {receiptMs:Int64}) "
			+ "SELECT toDayOfWeek(fromUnixTimestamp64Milli({reportFromMs:Int64} + o.hour_index * " + HOUR_MILLIS
			+ ", 'UTC')) AS weekday_index, "
			+ "toHour(fromUnixTimestamp64Milli({reportFromMs:Int64} + o.hour_index * " + HOUR_MILLIS + ", 'UTC')) "
			+ "AS hour_of_day, count() AS observed_hours, sum(s.actors) AS active_actor_hours "
			+ "FROM observed_slots AS o LEFT JOIN slot_actors AS s ON s.hour_index = o.hour_index "
			+ "GROUP BY weekday_index, hour_of_day";
	}

	/**
	 * @return the buckets of events per actor, with the actors that sent the event in the window as the eligible count
	 */
	private static String eventCountBuckets(ActorPlan plan, String eventName, List<Long> edges) {
		return "WITH per_actor AS (SELECT actor_id, count() AS event_count FROM (" + eventRows(plan, eventName) + ") "
			+ "GROUP BY actor_id) SELECT count() AS eligible" + bucketColumns(edges, "", "event_count")
			+ " FROM per_actor";
	}

	/**
	 * @return the buckets of each actor's longest run of consecutive UTC days with the event, with the actors that sent the
	 *         event in the window as the eligible count. A run is cut by a day without the event and cannot leave the window.
	 */
	private static String eventStreakBuckets(ActorPlan plan, String eventName, List<Long> edges) {
		return "WITH event_days AS (SELECT DISTINCT actor_id, day FROM (" + eventRows(plan, eventName) + ")), "
			+ "runs AS (SELECT actor_id, count() AS run_days FROM (SELECT actor_id, toInt64(day) - "
			+ "row_number() OVER (PARTITION BY actor_id ORDER BY day) AS run_key FROM event_days) "
			+ "GROUP BY actor_id, run_key), "
			+ "streaks AS (SELECT actor_id, max(run_days) AS streak_days FROM runs GROUP BY actor_id) "
			+ "SELECT count() AS eligible" + bucketColumns(edges, "", "streak_days") + " FROM streaks";
	}

	/**
	 * @return one row per event of the name in the window, with its actor and UTC day, for the actor kind and partition
	 */
	private static String eventRows(ActorPlan plan, String eventName) {
		return "SELECT actor_id, toDate(timestamp, 'UTC') AS day FROM events "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND actor_id != '' "
			+ "AND timestamp >= fromUnixTimestamp64Milli({reportFromMs:Int64}) "
			+ "AND timestamp < fromUnixTimestamp64Milli({reportToMs:Int64}) "
			+ "AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64})"
			+ ActorSql.nameFilter(List.of(eventName), "event_name") + ActorSql.partitionFilter(plan);
	}

	/**
	 * Builds one count column per bucket, {@code bucket_<i>}, for the values that meet the base condition. The last bucket
	 * has no upper edge.
	 *
	 * @param edges     the ascending lower edges of the buckets
	 * @param condition an extra condition every counted row meets, or empty for none
	 * @param value     the column the edges bound
	 * @return the leading-comma column list, empty when there are no edges
	 */
	private static String bucketColumns(List<Long> edges, String condition, String value) {
		StringBuilder columns = new StringBuilder();
		for (int index = 0; index < edges.size(); index++) {
			String lower = value + " >= " + edges.get(index);
			String range = index + 1 < edges.size() ? lower + " AND " + value + " < " + edges.get(index + 1) : lower;
			String predicate = condition.isEmpty() ? range : "(" + condition + ") AND " + range;
			columns.append(", countIf(").append(predicate).append(") AS bucket_").append(index);
		}
		return columns.toString();
	}
}
