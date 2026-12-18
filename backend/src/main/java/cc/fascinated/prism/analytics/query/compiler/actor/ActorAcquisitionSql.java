package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import java.util.List;

/**
 * SQL for acquisition: the network first touch of each actor, read from {@code actor_first_touch} at the pinned revision.
 * The value comes only from that table, never from events or from application memory, so a cohort's group is always the
 * entrant's original value however the actor later behaves.
 */
public final class ActorAcquisitionSql {

	/**
	 * Most distinct first-touch values a grouped cohort reports. Values beyond it fold into one {@code other} group, so
	 * the group count stays bounded before execution. The missing-value groups sit outside this cap and are never folded.
	 */
	static final int MAX_VALUE_GROUPS = 50;

	/**
	 * Builds the revision-scoped first-touch relation for one dimension. A winner whose first timestamp is outside the
	 * retained history or at or after the receipt watermark is dropped, so a future or expired winner is never reported.
	 * The relation is keyed by the actor's typed ID, and its {@code has_state} flag tells a missing state from a
	 * measured absent value.
	 *
	 * @param plan the plan, which names the dimension
	 * @param scan the day bounds and the pinned revision
	 * @return a subquery yielding {@code actor_id}, {@code has_state}, {@code present} and {@code value}, one row per actor
	 */
	static String relation(ActorPlan plan, ActorScan scan) {
		return relation(plan.acquisitionDimension(), scan);
	}

	/**
	 * Builds the first-touch relation for a named dimension. See {@link #relation(ActorPlan, ActorScan)}.
	 *
	 * @param dimension the first-touch dimension
	 * @param scan      the day bounds and the pinned revision
	 * @return the subquery
	 */
	static String relation(String dimension, ActorScan scan) {
		return "SELECT actor_id, toUInt8(1) AS has_state, tupleElement(state, 1) AS present, "
			+ "tupleElement(state, 2) AS value FROM ("
			+ "SELECT actor_id, argMinMerge(first_state) AS state FROM actor_first_touch "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
			+ "AND dimension = " + ClickHouseSql.literal(dimension) + " AND revision = {rulesRevision:UInt64} AND actor_id != '' "
			+ "GROUP BY actor_id "
			+ "HAVING min(first_at) >= fromUnixTimestamp64Milli({scanFromMs:Int64}) "
			+ "AND min(first_at) < fromUnixTimestamp64Milli({receiptMs:Int64}))";
	}

	/**
	 * Builds the set of actors with a first-activity event visible at the pinned watermark. An entrant in this set
	 * whose first touch is missing has an expected state that never arrived, so it is incomplete rather than unattributed.
	 *
	 * @param plan the plan, which names the first-activity events
	 * @return a subquery yielding {@code actor_id} and {@code expected}, one row per actor
	 */
	static String entryExpected(ActorPlan plan) {
		return entryExpected(plan.firstActivityNames());
	}

	/**
	 * Builds the entrant set for the given first-activity event names. See {@link #entryExpected(ActorPlan)}.
	 *
	 * @param firstActivityNames the pack's first-activity event names
	 * @return the subquery
	 */
	static String entryExpected(List<String> firstActivityNames) {
		if (firstActivityNames.isEmpty()) {
			return "SELECT '' AS actor_id, toUInt8(1) AS expected WHERE 0";
		}
		return "SELECT actor_id, toUInt8(1) AS expected FROM events "
			+ "WHERE project_id = {projectId:UUID} AND actor_kind = {actorKind:String} "
			+ "AND timestamp >= fromUnixTimestamp64Milli({scanFromMs:Int64}) "
			+ "AND timestamp < fromUnixTimestamp64Milli({reportToMs:Int64}) "
			+ "AND received_at < fromUnixTimestamp64Milli({receiptMs:Int64}) AND actor_id != ''"
			+ ActorSql.nameFilter(firstActivityNames, "event_name")
			+ " GROUP BY actor_id";
	}

	/**
	 * Builds the entrant relation of one acquisition group: the actors whose first touch holds the selected value, or the
	 * actors with no value for the dimension. The value is bound as a parameter, never interpolated.
	 *
	 * @param plan the plan, whose acquisition value names the group
	 * @param scan the day bounds and the pinned revision
	 * @return a subquery yielding one {@code actor_id} per selected actor
	 */
	static String selectorRelation(ActorPlan plan, ActorScan scan) {
		ActorAcquisitionValue selected = plan.acquisitionValue();
		if (selected.present()) {
			return "SELECT actor_id FROM (" + relation(plan, scan) + ") "
				+ "WHERE present = 1 AND value = {acquisitionValue:String}";
		}
		return "SELECT DISTINCT actor_id FROM (" + ActorSql.membership(plan, scan) + ") WHERE actor_id NOT IN (SELECT actor_id FROM ("
			+ relation(plan, scan) + ") WHERE present = 1)";
	}
}
