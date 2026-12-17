package cc.fascinated.prism.analytics.query.compiler;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * SQL pieces that the daily and cohort compilers share: literals, the membership relation and the parameters every
 * statement binds.
 */
final class ActorSql {

	/**
	 * Quotes a string as a ClickHouse literal. Names come from a project-type pack, so quoting is enough; the partition
	 * value is always bound as a parameter instead.
	 *
	 * @param value the text to quote
	 * @return the quoted literal
	 */
	static String literal(String value) {
		return "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'";
	}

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
		return " AND " + column + " IN (" + names.stream().map(ActorSql::literal).collect(Collectors.joining(", ")) + ")";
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
	 * and latest observed epoch millisecond of that day. Complete days come from grouped {@code actor_day}; the rest come
	 * from raw events received before the watermark. A partition forces raw events throughout, since {@code actor_day}
	 * does not carry partition properties.
	 *
	 * @param plan  the plan, for the kind, names and partition
	 * @param scan  the day bounds
	 * @return a subquery yielding {@code actor_id}, {@code day}, {@code observed_first_ms} and {@code observed_last_ms},
	 *         distinct per actor and day
	 */
	static String membership(ActorPlan plan, ActorScan scan) {
		String names = nameFilter(plan.qualifyingNames(), "event_name");
		boolean partitioned = plan.partitionValue() != null;
		String partitionFilter = partitioned
			? " AND " + partitionColumn(plan.partitionKey()) + " = {partitionValue:String}"
			: "";
		String rawEvents = "SELECT actor_id, toDate(timestamp, 'UTC') AS day, "
			+ "toUnixTimestamp64Milli(timestamp) AS first_ms, toUnixTimestamp64Milli(timestamp) AS last_ms FROM events "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} AND actor_id != '' "
			+ "AND timestamp >= fromUnixTimestamp64Milli({completeEndMs:Int64}) "
			+ "AND timestamp < fromUnixTimestamp64Milli({relationEndMs:Int64}) "
			+ "AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64})" + names + partitionFilter;
		String rows = rawEvents;
		if (!partitioned) {
			String completeDays = "SELECT actor_id, day, toUnixTimestamp64Milli(first_at) AS first_ms, "
				+ "toUnixTimestamp64Milli(last_at) AS last_ms FROM actor_day "
				+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
				+ "AND day >= {scanFrom:Date} AND day < {completeEnd:Date} AND actor_id != ''" + names;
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
		return day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
	}
}
