package cc.fascinated.prism.analytics.query.compiler.actor.session;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.source.ActorRows;
import cc.fascinated.prism.analytics.query.compiler.actor.source.SessionFact;
import cc.fascinated.prism.common.time.UtcDays;
import com.clickhouse.client.api.query.QuerySettings;
import java.util.List;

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

	/** Whether the first session's start was seen and it has ended. */
	private static final String SETTLED = "bitAnd(flags[1], 5) = 0";

	/**
	 * Builds the statement of one distribution for a bound plan.
	 *
	 * @param measure   the distribution to compute, one that no stored count answers
	 * @param eventName the event an event measure counts; {@code null} for the session measures
	 * @param plan      the plan, which carries the kind, stream and partition
	 * @param scan      the day bounds and the pinned revision
	 * @param settings  the read guardrails
	 * @return the statement, with one row
	 */
	public static ActorStatement statement(ActorDistributionMeasure measure, String eventName, ActorPlan plan,
		ActorScan scan, QuerySettings settings) {
		String sql = switch (measure) {
			case SECOND_SESSION_GAP_MS -> secondSessionGap(plan, measure.edges());
			case PLAYTIME_MS_BUCKETS -> playtimeBuckets(plan, measure.edges());
			case FIRST_SESSION_MS_BUCKETS, EARLY_DROPOFF, ACTIVITY_GRID ->
				throw new IllegalArgumentException(measure.wireName() + " is counted already");
			case EVENT_COUNT_PER_ACTOR_BUCKETS -> eventCountBuckets(plan, eventName, measure.edges());
			case EVENT_STREAK_DAYS_BUCKETS -> eventStreakBuckets(plan, eventName, measure.edges());
		};
		return new ActorStatement("distribution_" + measure.wireName(), sql, ActorSql.parameters(plan, scan), settings);
	}

	/**
	 * @return the gap from each settled first session's end to the actor's next session start, bucketed. Sessions are read
	 *         up to the receipt horizon, so a first session whose follow-up span is inside it is mature and its next start
	 *         is known. Uncensored first sessions that are not mature, settled or not, are pending; mature ones with no
	 *         next start are no second. The first session itself is dropped from the starts, so a zero-length session never
	 *         follows itself.
	 */
	private static String secondSessionGap(ActorPlan plan, List<Long> edges) {
		String until = "{horizonMs:Int64}";
		String followUpEnd = "ends[1] + " + FOLLOW_UP_DAYS * UtcDays.DAY_MILLIS;
		return "SELECT toInt64(countIf(mature)) AS eligible, toInt64(countIf(NOT censored_start AND NOT mature)) AS pending, "
			+ "toInt64(countIf(mature AND NOT has_next)) AS no_second, toInt64(countIf(censored_start)) AS censored"
			+ bucketColumns(edges, "mature AND has_next", "gap_ms") + " FROM (SELECT bitAnd(flags[1], 1) = 1 AS censored_start, "
			+ SETTLED + " AND " + followUpEnd + " <= " + until + " AS mature, "
			+ "arrayFirst(start -> start >= ends[1], arrayPopFront(starts)) AS next_start, "
			+ "next_start > 0 AND next_start <= " + followUpEnd + " AS has_next, next_start - ends[1] AS gap_ms FROM ("
			+ new ActorRows(plan.place(), plan.streamId()).since("{fromDay:Date}")
				.sessions("flags", SessionFact.FLAGS, "{reportFromMs:Int64}", until)
				.sessions("starts", SessionFact.START, "{reportFromMs:Int64}", until)
				.sessions("ends", SessionFact.END, "{reportFromMs:Int64}", until).sql()
			+ ") WHERE notEmpty(starts) AND starts[1] < {reportToMs:Int64})";
	}

	/**
	 * @return the playtime buckets: each actor's connected time inside the window, summed across its sessions before it is
	 *         bucketed. Only actors with some time in the window count.
	 */
	private static String playtimeBuckets(ActorPlan plan, List<Long> edges) {
		return "SELECT toInt64(count()) AS eligible" + bucketColumns(edges, "", "playtime_ms") + " FROM ("
			+ new ActorRows(plan.place(), plan.streamId()).since("{fromDay:Date}")
				.connected("playtime_ms", "{reportFromMs:Int64}", "{reportToMs:Int64}").sql() + ") WHERE playtime_ms > 0";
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
		return "SELECT actor_id, toDate(timestamp, 'UTC') AS day FROM " + ActorSql.EVENTS
			+ ActorSql.between("{reportFromMs:Int64}", "{reportToMs:Int64}") + ActorSql.nameFilter(List.of(eventName)) + ActorSql.partitionFilter(plan);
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
