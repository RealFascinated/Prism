package cc.fascinated.prism.analytics.query.compiler.actor.presence;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.source.ActorRows;
import cc.fascinated.prism.common.time.UtcDays;
import com.clickhouse.client.api.query.QuerySettings;
import java.util.Map;

/**
 * Builds the presence statements that read one row per actor: reach, first observations and acquisition. A series is
 * counted already.
 */
public final class ActorPresenceSql {

	private static final String FROM_DAY = "toDate(intDiv({fromMs:Int64}, 86400000))";

	/**
	 * Builds the count of the actors seen in a range. The network's reach counts actors by the hours they were observed in, with
	 * raw events only for an hour the range cuts through. A partition's reach counts who was connected to it at any moment
	 * of the range.
	 *
	 * @param plan     the presence plan
	 * @param scan     the day bounds and snapshot
	 * @param settings the read guardrails
	 * @return the statement, with one row that holds {@code reach}
	 */
	public static ActorStatement reach(ActorPresencePlan plan, ActorScan scan, QuerySettings settings) {
		ActorRows rows = new ActorRows(plan.place(), null).since(FROM_DAY);
		String sql = "SELECT toInt64(count()) AS reach FROM (" + inRange(plan, rows).sql() + ") WHERE " + reached(plan, scan);
		return new ActorStatement("reach", sql, parameters(plan, scan), settings);
	}

	private static ActorRows inRange(ActorPresencePlan plan, ActorRows rows) {
		return plan.partitionScope() ? rows.present("is_reached", "{fromMs:Int64}", "{toMs:Int64}") : rows.reached("is_reached");
	}

	/**
	 * @return the condition that an actor was there during the range, over the columns of {@link #inRange}
	 */
	private static String reached(ActorPresencePlan plan, ActorScan scan) {
		long from = plan.from().toEpochMilli();
		long to = Math.min(plan.to().toEpochMilli(), scan.receiptUntil().toEpochMilli());
		if (plan.partitionScope() || from % UtcDays.HOUR_MILLIS == 0 && to % UtcDays.HOUR_MILLIS == 0) {
			return "is_reached = 1";
		}
		return "(is_reached = 1 OR actor_id IN (SELECT actor_id FROM " + ActorSql.EVENTS
			+ ActorSql.nameFilter(plan.qualifyingNames())
			+ ActorSql.between("greatest({fromMs:Int64}, {scanFromMs:Int64})", "{toMs:Int64}")
			+ " AND (timestamp < fromUnixTimestamp64Milli({hourFrom:Int64} * 3600000) "
			+ "OR timestamp >= fromUnixTimestamp64Milli({hourTo:Int64} * 3600000))))";
	}

	/**
	 * Builds the acquisition breakdown of the scoped actor set in one pass: the first-touch value of each actor, counted
	 * once, with an actor who has no value grouped as absent. A windowed set keeps the actors {@link #reach} counts; the
	 * retained set keeps every actor the scope has in history. An actor that entered but whose first touch has not arrived
	 * is incomplete.
	 * <p>
	 * Every row also carries the total and the incomplete count of the whole set, so no second read is needed. Incomplete
	 * entries are not groups; their row sorts last and the caller skips it. Groups are ordered by count, then state, then
	 * value, so ties never reorder between runs.
	 *
	 * @param plan     the presence plan, which names the dimension and the group limit
	 * @param scan     the day bounds and snapshot
	 * @param settings the read guardrails
	 * @return the statement, with at most {@code limit + 1} rows: {@code kind}, {@code label}, {@code n}, {@code total},
	 *         {@code incomplete}; no rows when the set is empty
	 */
	public static ActorStatement acquisition(ActorPresencePlan plan, ActorScan scan, QuerySettings settings) {
		ActorRows rows = new ActorRows(plan.place(), null)
			.touch("touch", plan.acquisitionDimension())
			.entered("has_entered", "{relationEnd:Date}");
		String members;
		if (plan.windowMembership()) {
			inRange(plan, rows).since(FROM_DAY);
			members = reached(plan, scan);
		} else {
			members = "first_ms != " + ActorRows.NEVER;
			if (plan.partitionScope()) {
				rows.firstConnected("first_ms");
			} else {
				rows.firstSeen("first_ms");
			}
		}
		String hasValue = ActorAcquisitionSql.hasValue("touch");
		String sql = "SELECT kind, label, n, total, incomplete FROM (SELECT kind, label, n, sum(n) OVER () AS total, "
			+ "sumIf(n, kind = 'incomplete') OVER () AS incomplete FROM ("
			+ "SELECT multiIf(" + hasValue + ", 'value', touch.1 = 1, 'absent', has_entered = 1, 'incomplete', 'absent') AS kind, "
			+ ActorAcquisitionSql.value("touch") + " AS label, toInt64(count()) AS n FROM (" + rows.sql() + ") WHERE " + members
			+ " GROUP BY kind, label)) "
			+ "ORDER BY kind = 'incomplete' ASC, n DESC, kind ASC, label ASC LIMIT " + (plan.limit() + 1);
		return new ActorStatement("acquisition", sql, parameters(plan, scan), settings);
	}

	/**
	 * Binds every named parameter a presence statement uses. Instants are epoch milliseconds, days are {@code Date}
	 * strings, and the as-of instant is both the watermark and the horizon. The whole hours of the range are kept inside
	 * the scanned days.
	 */
	private static Map<String, Object> parameters(ActorPresencePlan plan, ActorScan scan) {
		Map<String, Object> parameters = ActorSql.scanParameters(plan.projectId(), plan.kind(), plan.partitionValue(), scan);
		long horizon = scan.receiptUntil().toEpochMilli();
		long from = plan.from().toEpochMilli();
		parameters.put("fromMs", from);
		parameters.put("toMs", Math.min(plan.to().toEpochMilli(), horizon));
		long hourFrom = Math.max(Math.ceilDiv(from, UtcDays.HOUR_MILLIS), scan.scanFrom().toEpochDay() * UtcDays.DAY_HOURS);
		parameters.put("hourFrom", hourFrom);
		parameters.put("hourTo", Math.max(hourFrom, Math.min(plan.to().toEpochMilli(), horizon) / UtcDays.HOUR_MILLIS));
		return Map.copyOf(parameters);
	}
}
