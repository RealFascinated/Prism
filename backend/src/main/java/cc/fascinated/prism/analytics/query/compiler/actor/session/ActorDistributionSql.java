package cc.fascinated.prism.analytics.query.compiler.actor.session;

import com.clickhouse.client.api.query.QuerySettings;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorCoverage;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.RetentionMatrixSql;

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

	/** One UTC hour in milliseconds, the unit of the activity grid. */
	private static final long HOUR_MILLIS = 3_600_000L;

	/** Columns the first-session measures read from a session. */
	private static final List<String> FIRST_SESSION_COLUMNS =
		List.of("stream_id", "estimated", "incomplete", "left_censored", "close_reason", ActorSessionSql.CONNECTED_MS);

	/**
	 * The first session per actor that starts in the window, picked by one aggregation without a sort; ties on start time
	 * go to the lower stream. {@code is_settled} is set when it is complete, closed and not left-censored.
	 */
	private static final String SETTLED_FIRSTS = "first_sessions AS (SELECT actor_id, first.1 AS left_censored, "
		+ "first.2 AS incomplete, first.3 AS close_reason, first.4 AS estimated, first.5 AS connected_ms, "
		+ "toUInt8(first.1 = 0 AND first.2 = 0 AND first.3 NOT IN ('open', 'pending')) AS is_settled FROM ("
		+ "SELECT actor_id, argMin((left_censored, incomplete, close_reason, estimated, connected_ms), "
		+ "(start_ms, stream_id)) AS first FROM visible_sessions GROUP BY actor_id))";

	/** The first-session counts that every first-session statement starts its select list with. */
	private static final String FIRST_SESSION_COUNTS = "SELECT toInt64(countIf(left_censored = 1)) AS censored, "
		+ "toInt64(countIf(is_settled = 0 AND left_censored = 0)) AS pending, "
		+ "toInt64(countIf(is_settled = 1)) AS eligible, toInt64(countIf(is_settled = 1 AND estimated = 1)) AS estimated";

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
		parameters.put("followToMs", ((Number) parameters.get("receiptMs")).longValue() + 1);
		parameters.put("historyFromMs", ActorSql.dayStartMillis(coverage.historyFromDay()));
		String sql = switch (measure) {
			case FIRST_SESSION_MS_BUCKETS -> firstSessionBuckets(plan, measure.edges());
			case EARLY_DROPOFF -> earlyDropoff(plan);
			case SECOND_SESSION_GAP_MS -> secondSessionGap(plan, measure.edges());
			case PLAYTIME_MS_BUCKETS -> playtimeBuckets(plan, measure.edges());
			case ACTIVITY_GRID -> activityGrid(plan, scan);
			case EVENT_COUNT_PER_ACTOR_BUCKETS -> eventCountBuckets(plan, eventName, measure.edges());
			case EVENT_STREAK_DAYS_BUCKETS -> eventStreakBuckets(plan, eventName, measure.edges());
		};
		return new ActorStatement("distribution_" + measure.wireName(), sql, Map.copyOf(parameters), settings);
	}

	/**
	 * @return the first-session connected-length buckets, with the censored, pending and estimated counts
	 */
	private static String firstSessionBuckets(ActorPlan plan, List<Long> edges) {
		return "WITH " + ActorSessionSql.versions(plan, "reportFromMs", "reportToMs", FIRST_SESSION_COLUMNS) + ", "
			+ SETTLED_FIRSTS + " " + FIRST_SESSION_COUNTS
			+ bucketColumns(edges, "is_settled = 1", "connected_ms")
			+ " FROM first_sessions";
	}

	/**
	 * @return the early drop-off count: settled first sessions whose connected length is under the drop-off threshold
	 */
	private static String earlyDropoff(ActorPlan plan) {
		return "WITH " + ActorSessionSql.versions(plan, "reportFromMs", "reportToMs", FIRST_SESSION_COLUMNS) + ", "
			+ SETTLED_FIRSTS + " " + FIRST_SESSION_COUNTS + ", "
			+ "toInt64(countIf(is_settled = 1 AND connected_ms < " + RetentionMatrixSql.DROPPED_OFF_MILLIS + ")) AS dropped "
			+ "FROM first_sessions";
	}

	/**
	 * @return the gap from each settled first session's end to the actor's next session start, bucketed. Sessions are read
	 *         up to the receipt horizon, so a first session whose follow-up span is inside it is mature and its next start
	 *         is known. Uncensored first sessions that are not mature, settled or not, are pending; mature ones with no
	 *         next start are no second. Each actor's starts are sorted once and the first session itself is dropped
	 *         from them, so a zero-length session never follows itself.
	 */
	private static String secondSessionGap(ActorPlan plan, List<Long> edges) {
		String followUpSpan = String.valueOf(FOLLOW_UP_DAYS * ActorSql.DAY_MILLIS);
		return "WITH " + ActorSessionSql.versions(plan, "reportFromMs", "followToMs",
				List.of("stream_id", "left_censored", "incomplete", "close_reason")) + ", "
			+ "per_actor AS (SELECT actor_id, arraySort(groupArray(start_ms)) AS starts, "
			+ "argMinIf((left_censored, incomplete, close_reason, end_ms), (start_ms, stream_id), "
			+ "start_ms < {reportToMs:Int64}) AS first, countIf(start_ms < {reportToMs:Int64}) AS first_count "
			+ "FROM visible_sessions GROUP BY actor_id HAVING first_count > 0), "
			+ "firsts AS (SELECT first.1 AS left_censored, first.1 = 0 AND first.2 = 0 AND first.3 NOT IN ('open', 'pending') "
			+ "AS is_settled, first.4 AS end_ms, arrayFirst(x -> x >= first.4, arrayPopFront(starts)) AS next_start "
			+ "FROM per_actor), "
			+ "gaps AS (SELECT left_censored, is_settled AND end_ms + " + followUpSpan + " <= {receiptMs:Int64} AS mature, "
			+ "next_start > 0 AND next_start <= end_ms + " + followUpSpan + " AS has_next, next_start - end_ms AS gap_ms "
			+ "FROM firsts) "
			+ "SELECT toInt64(countIf(mature)) AS eligible, toInt64(countIf(left_censored = 0 AND NOT mature)) AS pending, "
			+ "toInt64(countIf(mature AND NOT has_next)) AS no_second, toInt64(countIf(left_censored = 1)) AS censored"
			+ bucketColumns(edges, "mature AND has_next", "gap_ms") + " FROM gaps";
	}

	/**
	 * @return the playtime buckets: each actor's connected time inside the window, summed across its sessions before it is
	 *         bucketed. Only actors with some time in the window count.
	 */
	private static String playtimeBuckets(ActorPlan plan, List<Long> edges) {
		return "WITH " + ActorSessionSql.versions(plan, "scanFromMs", "reportToMs", List.of("arraySum(r -> greatest("
			+ "toInt64(0), least(toInt64(tupleElement(r, 2)), {reportToMs:Int64}) - greatest(toInt64(tupleElement(r, 1)), "
			+ "{reportFromMs:Int64})), connected_ranges) AS window_ms")) + ", "
			+ "playtime AS (SELECT actor_id, sum(window_ms) AS playtime_ms FROM visible_sessions "
			+ "WHERE end_ms > {reportFromMs:Int64} "
			+ "GROUP BY actor_id HAVING playtime_ms > 0) "
			+ "SELECT toInt64(count()) AS eligible" + bucketColumns(edges, "", "playtime_ms") + " FROM playtime";
	}

	/**
	 * @return one row per weekday and hour of the window's observed hours: the hours observed, and the actor-hours active in
	 *         them. A ranged session is split at UTC hour boundaries, and an hour counts once per actor. An hour is observed
	 *         only when it lies after the retained history and ends at or before the watermark.
	 */
	private static String activityGrid(ActorPlan plan, ActorScan scan) {
		long hourCount = (ChronoUnit.DAYS.between(scan.firstDay(), scan.lastDay()) + 1) * 24;
		return "WITH " + ActorSessionSql.versions(plan, "scanFromMs", "reportToMs", List.of("connected_ranges")) + ", "
			+ "ranges AS (SELECT actor_id, toInt64(tupleElement(r, 1)) AS range_start, "
			+ "toInt64(tupleElement(r, 2)) AS range_end FROM visible_sessions ARRAY JOIN connected_ranges AS r "
			+ "WHERE end_ms > {reportFromMs:Int64}), "
			+ "clipped_hours AS (SELECT actor_id, intDiv(greatest(range_start, {reportFromMs:Int64}) - {reportFromMs:Int64}, "
			+ HOUR_MILLIS + ") AS first_hour, intDiv(least(range_end, {reportToMs:Int64}) - 1 - {reportFromMs:Int64}, "
			+ HOUR_MILLIS + ") AS last_hour FROM ranges WHERE range_end > range_start AND range_end > {reportFromMs:Int64} "
			+ "AND range_start < {reportToMs:Int64}), "
			+ "active_hours AS (SELECT actor_id, hour_index FROM (SELECT actor_id, "
			+ "arrayJoin(range(first_hour, last_hour + 1)) AS hour_index FROM clipped_hours) GROUP BY actor_id, hour_index), "
			+ "slot_actors AS (SELECT hour_index, toInt64(count()) AS actors FROM active_hours GROUP BY hour_index), "
			+ "observed_slots AS (SELECT toInt64(number) AS hour_index FROM numbers(" + hourCount + ") "
			+ "WHERE {reportFromMs:Int64} + toInt64(number) * " + HOUR_MILLIS + " >= {historyFromMs:Int64} "
			+ "AND {reportFromMs:Int64} + (toInt64(number) + 1) * " + HOUR_MILLIS + " <= {receiptMs:Int64}) "
			+ "SELECT toDayOfWeek(fromUnixTimestamp64Milli({reportFromMs:Int64} + o.hour_index * " + HOUR_MILLIS
			+ ", 'UTC')) AS weekday_index, "
			+ "toHour(fromUnixTimestamp64Milli({reportFromMs:Int64} + o.hour_index * " + HOUR_MILLIS + ", 'UTC')) "
			+ "AS hour_of_day, toInt64(count()) AS observed_hours, sum(s.actors) AS active_actor_hours "
			+ "FROM observed_slots AS o LEFT JOIN slot_actors AS s ON s.hour_index = o.hour_index "
			+ "GROUP BY weekday_index, hour_of_day";
	}

	/**
	 * @return the buckets of events per actor, with the actors that sent the event in the window as the eligible count
	 */
	private static String eventCountBuckets(ActorPlan plan, String eventName, List<Long> edges) {
		return "WITH per_actor AS (SELECT actor_id, count() AS event_count FROM (" + eventRows(plan, eventName)
			+ ") GROUP BY actor_id) SELECT toInt64(count()) AS eligible" + bucketColumns(edges, "", "event_count")
			+ " FROM per_actor";
	}

	/**
	 * @return the buckets of each actor's longest run of consecutive UTC days with the event, with the actors that sent the
	 *         event in the window as the eligible count. A run is cut by a day without the event and cannot leave the window.
	 */
	private static String eventStreakBuckets(ActorPlan plan, String eventName, List<Long> edges) {
		return "WITH per_actor AS (SELECT actor_id, arraySort(groupUniqArray(toInt32(day))) AS days FROM ("
			+ eventRows(plan, eventName) + ") GROUP BY actor_id), "
			+ "streaks AS (SELECT arrayMax(arrayMap(run -> length(run), "
			+ "arraySplit((day, gap) -> gap > 1, days, arrayDifference(days)))) AS streak_days FROM per_actor) "
			+ "SELECT toInt64(count()) AS eligible" + bucketColumns(edges, "", "streak_days") + " FROM streaks";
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
