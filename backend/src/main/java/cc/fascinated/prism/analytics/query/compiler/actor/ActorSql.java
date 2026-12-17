package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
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


	/**
	 * Builds an {@code AND column IN (...)} filter over event names.
	 *
	 * @param names  the event names; empty means no filter
	 * @param column the name column the filter applies to
	 * @return the filter with its leading {@code AND}, or an empty string
	 */
	static String nameFilter(List<String> names, String column) {
		if (names.isEmpty()) {
			return "";
		}
		return " AND " + column + " IN (" + names.stream().map(ClickHouseSql::literal).collect(Collectors.joining(", ")) + ")";
	}

	/**
	 * Reads a partition property as text. The key is validated by the compiler before it reaches this method.
	 *
	 * @param key the property key
	 * @return the SQL expression for the property's text
	 */
	static String partitionColumn(String key) {
		return "toString(properties.`" + key + "`)";
	}

	/**
	 * Builds the exact membership relation: one row per actor and UTC day with a qualifying event, carrying the earliest
	 * and latest observed epoch millisecond of that day. Settled days come from grouped {@code actor_day}; the rest come
	 * from raw events received before the watermark. A partition forces raw events throughout, since {@code actor_day}
	 * does not carry partition properties.
	 *
	 * @param plan  the plan, for the kind, names and partition
	 * @param scan  the day bounds
	 * @return a subquery yielding {@code actor_id}, {@code day}, {@code observed_first_ms} and {@code observed_last_ms},
	 *         distinct per actor and day
	 */
	static String membership(ActorPlan plan, ActorScan scan) {
		return membership(plan.qualifyingNames(), plan.partitionKey(), plan.partitionValue(), scan);
	}

	/**
	 * Builds the membership relation from its parts, so a query that has no {@link ActorPlan} can read the same rows.
	 * See {@link #membership(ActorPlan, ActorScan)} for what the rows hold.
	 *
	 * @param names          the qualifying event names; empty counts every event of the kind
	 * @param partitionKey   the partition property key, or {@code null} when the partition is not filtered
	 * @param partitionValue the partition value, or {@code null} for every partition
	 * @param scan           the day bounds
	 * @return the subquery
	 */
	static String membership(List<String> names, String partitionKey, String partitionValue, ActorScan scan) {
		String nameFilter = nameFilter(names, "event_name");
		boolean partitioned = partitionValue != null;
		String partitionFilter = partitioned
			? " AND " + partitionColumn(partitionKey) + " = {partitionValue:String}"
			: "";
		String rawEvents = "SELECT actor_id, toDate(timestamp, 'UTC') AS day, "
			+ "toUnixTimestamp64Milli(timestamp) AS first_ms, toUnixTimestamp64Milli(timestamp) AS last_ms FROM events "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND actor_id != '' "
			+ "AND timestamp >= fromUnixTimestamp64Milli({completeEndMs:Int64}) "
			+ "AND timestamp < fromUnixTimestamp64Milli({relationEndMs:Int64}) "
			+ "AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64})" + nameFilter + partitionFilter;
		String rows = rawEvents;
		if (!partitioned) {
			String completeDays = "SELECT actor_id, day, toUnixTimestamp64Milli(first_at) AS first_ms, "
				+ "toUnixTimestamp64Milli(last_at) AS last_ms FROM actor_day "
				+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
				+ "AND day >= {scanFrom:Date} AND day < {completeEnd:Date} AND actor_id != ''" + nameFilter;
			rows = completeDays + " UNION ALL " + rawEvents;
		}
		return "SELECT actor_id, day, min(first_ms) AS observed_first_ms, max(last_ms) AS observed_last_ms "
			+ "FROM (" + rows + ") GROUP BY actor_id, day";
	}

	/**
	 * Builds the parameters every statement of a plan binds. Days are {@code Date} strings and instants are epoch
	 * milliseconds, which the statements convert with {@code fromUnixTimestamp64Milli}.
	 *
	 * @param plan the plan
	 * @param scan the day bounds
	 * @return the parameters, unmodifiable
	 */
	static Map<String, Object> parameters(ActorPlan plan, ActorScan scan) {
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
		if (plan.acquisitionDimension() != null) {
			parameters.put("acquisitionDimension", plan.acquisitionDimension());
		}
		if (plan.acquisitionValue() != null && plan.acquisitionValue().present()) {
			parameters.put("acquisitionValue", plan.acquisitionValue().value());
		}
		if (plan.partitionValue() != null) {
			parameters.put("partitionValue", plan.partitionValue());
		}
		if (plan.streamId() != null) {
			parameters.put("streamId", plan.streamId());
		}
		return Map.copyOf(parameters);
	}

	/**
	 * @param day a UTC day
	 * @return the epoch millisecond of the day's first instant
	 */
	static long dayStartMillis(LocalDate day) {
		return UtcDays.startOfDay(day).toEpochMilli();
	}
}
