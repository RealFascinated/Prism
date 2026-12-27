package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScope;
import cc.fascinated.prism.common.time.UtcDays;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * SQL pieces that the daily and cohort compilers share: literals, the membership relation and the parameters every
 * statement binds.
 */
public final class ActorSql {

	/** One UTC day in milliseconds. */
	public static final long DAY_MILLIS = 86_400_000L;

	/** Length of the weekly rolling window, in days. */
	public static final int WEEK_DAYS = 7;

	/** Length of the monthly rolling window, in days. */
	public static final int MONTH_DAYS = 30;

	/** The group that holds every resolved entrant; churn is only reported for it. */
	public static final String ALL_GROUP = "all";

	/**
	 * Builds an {@code AND column IN (...)} filter over event names.
	 *
	 * @param names  the event names; empty means no filter
	 * @param column the name column the filter applies to
	 * @return the filter with its leading {@code AND}, or an empty string
	 */
	public static String nameFilter(List<String> names, String column) {
		if (names.isEmpty()) {
			return "";
		}
		return " AND " + column + " IN (" + names.stream().map(ClickHouseSql::literal).collect(Collectors.joining(", ")) + ")";
	}

	/**
	 * Reads an event property as text. The key is validated by the compiler before it reaches this method.
	 *
	 * @param key the property key
	 * @return the SQL expression for the property's text
	 */
	public static String propertyText(String key) {
		return "toString(properties.`" + key + "`)";
	}

	/**
	 * Builds the partition condition over raw events: the partition's own events, plus the proxied events a proxy routed to
	 * one of the partition's alternate names. The two branches are the only OR in the condition.
	 *
	 * @param plan the plan, for the partition key, value and alternate names
	 * @return an {@code AND} filter, or an empty string when the query selects every partition
	 */
	public static String partitionFilter(ActorPlan plan) {
		return partitionFilter(plan.partitionKey(), plan.partitionValue(), plan.partitionNames());
	}

	/**
	 * Builds the partition condition from its parts; see {@link #partitionFilter(ActorPlan)}.
	 *
	 * @param partitionKey   the partition property key
	 * @param partitionValue the partition value, or {@code null} for every partition
	 * @param partitionNames the alternate names routed to the partition, empty when there are none
	 * @return an {@code AND} filter, or an empty string when the query selects every partition
	 */
	public static String partitionFilter(String partitionKey, String partitionValue, List<String> partitionNames) {
		if (partitionValue == null) {
			return "";
		}
		String ownEvents = propertyText(partitionKey) + " = {partitionValue:String}";
		if (partitionNames.isEmpty()) {
			return " AND " + ownEvents;
		}
		String routedEvents = propertyText(ServerScope.SERVER_NAME_PROPERTY) + " IN ("
			+ partitionNames.stream().map(ClickHouseSql::literal).collect(Collectors.joining(", ")) + ")";
		return " AND (" + ownEvents + " OR " + routedEvents + ")";
	}

	/**
	 * Builds the exact membership relation: one row per actor and UTC day with a qualifying event, carrying the earliest
	 * and latest observed epoch millisecond of that day. Settled days come from grouped {@code actor_day}; the rest come
	 * from raw events received before the watermark. A partition forces raw events throughout, since {@code actor_day}
	 * does not carry partition properties.
	 *
	 * @param plan  the plan, for the kind, names and partition
	 * @return a subquery yielding {@code actor_id}, {@code day}, {@code observed_first_ms} and {@code observed_last_ms},
	 *         distinct per actor and day
	 */
	public static String membership(ActorPlan plan) {
		return membership(plan.qualifyingNames(), plan.partitionKey(), plan.partitionValue(), plan.partitionNames(),
			plan.segmentCondition());
	}

	/**
	 * Builds the membership relation from its parts, so a query that has no {@link ActorPlan} can read the same rows.
	 * See {@link #membership(ActorPlan)} for what the rows hold.
	 *
	 * @param names          the qualifying event names; empty counts every event of the kind
	 * @param partitionKey   the partition property key, or {@code null} when the partition is not filtered
	 * @param partitionValue the partition value, or {@code null} for every partition
	 * @param partitionNames the alternate names routed to the partition, empty when there are none
	 * @param segmentCondition the segment predicate over {@code actor_id}, or {@code null} to keep every actor
	 * @return the subquery
	 */
	public static String membership(List<String> names, String partitionKey, String partitionValue,
		List<String> partitionNames, String segmentCondition) {
		String rows = sourceRows(names, partitionKey, partitionValue, partitionNames, null, true, "{scanFrom:Date}",
			"{completeEndMs:Int64}");
		String segmentFilter = segmentCondition == null ? "" : " WHERE " + segmentCondition;
		return "SELECT actor_id, day, min(first_ms) AS observed_first_ms, max(last_ms) AS observed_last_ms "
			+ "FROM (" + rows + ")" + segmentFilter + " GROUP BY actor_id, day";
	}

	/**
	 * Builds the active days of the plan's actors with nothing but the actor and the day: no timestamps, no grouping, and a
	 * day an actor was active on may appear more than once. Callers that count distinct days aggregate it themselves, so
	 * the rows are read and hashed once. The segment predicate is pushed into both sources so they prune before reading.
	 * Binds the read start through {@link #bindReadFrom}.
	 *
	 * @param plan the plan, for the kind, names, partition and segment
	 * @return a subquery yielding {@code actor_id} and {@code day}
	 */
	public static String activeDays(ActorPlan plan) {
		return sourceRows(plan.qualifyingNames(), plan.partitionKey(), plan.partitionValue(), plan.partitionNames(),
			plan.segmentCondition(), false, "{readFrom:Date}", "{rawFromMs:Int64}");
	}

	/**
	 * Builds the active days of the plan's actors with the earliest and latest observed millisecond of each source row, for
	 * a caller that folds the extrema itself. A day an actor was active on may appear more than once.
	 *
	 * @param plan the plan, for the kind, names, partition and segment
	 * @return a subquery yielding {@code actor_id}, {@code day}, {@code first_ms} and {@code last_ms}
	 */
	public static String observedDays(ActorPlan plan) {
		return sourceRows(plan.qualifyingNames(), plan.partitionKey(), plan.partitionValue(), plan.partitionNames(),
			plan.segmentCondition(), true, "{readFrom:Date}", "{rawFromMs:Int64}");
	}

	/**
	 * Binds the lower bound of the days {@link #activeDays} and {@link #observedDays} read. Settled days come from
	 * {@code actor_day} from that day, and raw events from the later of that day and the first unsettled day.
	 *
	 * @param parameters the plan's parameters, which gain {@code readFrom} and {@code rawFromMs}
	 * @param scan       the day bounds
	 * @param readFrom   the first day to read, never before {@link ActorScan#scanFrom()}
	 */
	public static void bindReadFrom(Map<String, Object> parameters, ActorScan scan, LocalDate readFrom) {
		parameters.put("readFrom", readFrom.toString());
		parameters.put("rawFromMs", dayStartMillis(scan.completeEnd().isAfter(readFrom) ? scan.completeEnd() : readFrom));
	}

	/**
	 * Builds the source rows of the membership: settled days from grouped {@code actor_day}, the rest from raw events
	 * received before the watermark. A partition forces raw events throughout.
	 *
	 * @param segmentCondition the segment predicate over {@code actor_id}, or {@code null}
	 * @param times            whether the rows carry {@code first_ms} and {@code last_ms}
	 * @param readFromDay      the Date expression the settled days start from
	 * @param rawFromMs        the Int64 expression the raw events start from
	 */
	private static String sourceRows(List<String> names, String partitionKey, String partitionValue,
		List<String> partitionNames, String segmentCondition, boolean times, String readFromDay, String rawFromMs) {
		String nameFilter = nameFilter(names, "event_name");
		String segmentFilter = segmentCondition == null ? "" : " AND (" + segmentCondition + ")";
		String partitionFilter = partitionFilter(partitionKey, partitionValue, partitionNames);
		String rawColumns = times
			? "actor_id, toDate(timestamp, 'UTC') AS day, toUnixTimestamp64Milli(timestamp) AS first_ms, "
				+ "toUnixTimestamp64Milli(timestamp) AS last_ms"
			: "actor_id, toDate(timestamp, 'UTC') AS day";
		String rawEvents = "SELECT " + rawColumns + " FROM events "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND actor_id != '' "
			+ "AND timestamp >= fromUnixTimestamp64Milli(" + rawFromMs + ") "
			+ "AND timestamp < fromUnixTimestamp64Milli({relationEndMs:Int64}) "
			+ "AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64})" + nameFilter + partitionFilter
			+ segmentFilter;
		if (partitionValue != null) {
			return rawEvents;
		}
		String dayColumns = times
			? "actor_id, day, toUnixTimestamp64Milli(first_at) AS first_ms, toUnixTimestamp64Milli(last_at) AS last_ms"
			: "actor_id, day";
		String completeDays = "SELECT " + dayColumns + " FROM actor_day "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
			+ "AND day >= " + readFromDay + " AND day < {completeEnd:Date} AND actor_id != ''" + nameFilter
			+ segmentFilter;
		return completeDays + " UNION ALL " + rawEvents;
	}

	/**
	 * Builds the parameters every statement of a plan binds. Days are {@code Date} strings and instants are epoch
	 * milliseconds, which the statements convert with {@code fromUnixTimestamp64Milli}.
	 *
	 * @param plan the plan
	 * @param scan the day bounds
	 * @return the parameters, unmodifiable
	 */
	public static Map<String, Object> parameters(ActorPlan plan, ActorScan scan) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("projectId", plan.projectId().toString());
		parameters.put("actorKind", plan.kind());
		parameters.put("scanFrom", scan.scanFrom().toString());
		parameters.put("completeEnd", scan.completeEnd().toString());
		parameters.put("fromDay", scan.firstDay().toString());
		parameters.put("lastDay", scan.lastDay().toString());
		parameters.put("scanFromMs", dayStartMillis(scan.scanFrom()));
		parameters.put("completeEndMs", dayStartMillis(scan.completeEnd()));
		parameters.put("relationEndMs", dayStartMillis(scan.relationEnd()));
		parameters.put("reportFromMs", dayStartMillis(scan.firstDay()));
		parameters.put("reportToMs", dayStartMillis(scan.lastDay().plusDays(1)));
		parameters.put("receiptMs", scan.receiptUntil().toEpochMilli());
		parameters.put("revision", scan.publishedRevision());
		parameters.put("rulesRevision", scan.publishedRulesRevision());
		if (plan.acquisitionValue() != null && plan.acquisitionValue().present()) {
			parameters.put("acquisitionValue", plan.acquisitionValue().value());
		}
		if (plan.partitionValue() != null) {
			parameters.put("partitionValue", plan.partitionValue());
		}
		if (plan.streamId() != null) {
			parameters.put("streamId", plan.streamId());
		}
		if (plan.actorId() != null) {
			parameters.put("actorId", plan.actorId());
		}
		return Map.copyOf(parameters);
	}

	/**
	 * @param day a UTC day
	 * @return the epoch millisecond of the day's first instant
	 */
	public static long dayStartMillis(LocalDate day) {
		return UtcDays.startOfDay(day).toEpochMilli();
	}
}
