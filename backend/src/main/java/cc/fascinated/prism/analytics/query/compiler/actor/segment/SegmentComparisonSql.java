package cc.fascinated.prism.analytics.query.compiler.actor.segment;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.source.ActorRows;
import cc.fascinated.prism.analytics.query.dto.segment.SegmentComparisonEvent;
import cc.fascinated.prism.common.time.UtcDays;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the statement of a segment comparison. The baseline is the actors that sent the baseline event on one UTC day.
 * Each baseline actor is matched when it also sent the split event that day, and every actor is read once: its return is
 * whether it was active on the seventh day after, and its connected time is summed over the first through seventh days.
 * Sessions are read at the pinned revision, as the distribution statements read them, so zero-time actors stay in the
 * baseline with a zero.
 */
public final class SegmentComparisonSql {

	/** Days after the baseline day on which the return is read. */
	public static final long OUTCOME_DAY_OFFSET = 7L;

	/** Day after the baseline day from which connected time counts. */
	private static final long CONNECTED_FROM_OFFSET = 1L;

	/** Day after the outcome day, the exclusive end of the connected time. */
	private static final long CONNECTED_TO_OFFSET = OUTCOME_DAY_OFFSET + 1L;

	/**
	 * Builds the statement. It returns one row per matched flag, carrying the group's size, its returns and its connected
	 * milliseconds; a group with no actors returns no row.
	 *
	 * @param plan        the plan, which carries the kind, the partition and the activity names of the return
	 * @param scan        the day bounds and the pinned revision
	 * @param baselineDay the UTC day the baseline is taken from
	 * @param baseline    the event that puts an actor in the baseline
	 * @param split       the event that puts a baseline actor in the matched group
	 * @param settings    the read guardrails
	 * @return the statement
	 */
	public static ActorStatement statement(ActorPlan plan, ActorScan scan, LocalDate baselineDay,
		SegmentComparisonEvent baseline, SegmentComparisonEvent split, QuerySettings settings) {
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		parameters.put("baselineFromMs", UtcDays.startMillis(baselineDay));
		parameters.put("baselineToMs", UtcDays.startMillis(baselineDay.plusDays(1)));
		parameters.put("outcomeDay", baselineDay.plusDays(OUTCOME_DAY_OFFSET).toString());
		parameters.put("connectedFromMs", UtcDays.startMillis(baselineDay.plusDays(CONNECTED_FROM_OFFSET)));
		parameters.put("connectedToMs", UtcDays.startMillis(baselineDay.plusDays(CONNECTED_TO_OFFSET)));
		String outcomes = new ActorRows(plan.place(), plan.streamId())
			.since("toDate(" + baselineDay.toEpochDay() + ")")
			.days("days", plan.activeDays())
			.connected("connected_ms", "{connectedFromMs:Int64}", "{connectedToMs:Int64}")
			.sql();
		String sql = "WITH baseline_ids AS (" + eventActors(plan, baseline) + "), "
			+ "matched_ids AS (" + eventActors(plan, split) + ") "
			+ "SELECT toUInt8(actor_id IN (SELECT actor_id FROM matched_ids)) AS matched, count() AS size, "
			+ "sum(has(outcomes.days, toUInt16({outcomeDay:Date}))) AS returned, "
			+ "sum(outcomes.connected_ms) AS connected_total "
			+ "FROM baseline_ids LEFT JOIN (" + outcomes + ") AS outcomes USING (actor_id) GROUP BY matched";
		return new ActorStatement("segment_comparison", sql, Map.copyOf(parameters), settings);
	}

	/**
	 * Builds the actors that sent one event on the baseline day, with the optional property equal to its value.
	 *
	 * @return a subquery yielding distinct {@code actor_id}
	 */
	private static String eventActors(ActorPlan plan, SegmentComparisonEvent event) {
		String propertyFilter = event.property() == null ? ""
			: " AND " + ActorSql.propertyText(event.property()) + " = " + ClickHouseSql.literal(event.value());
		return "SELECT DISTINCT actor_id FROM " + ActorSql.EVENTS
			+ ActorSql.between("{baselineFromMs:Int64}", "{baselineToMs:Int64}")
			+ ActorSql.nameFilter(List.of(event.eventName())) + propertyFilter + ActorSql.partitionFilter(plan);
	}
}
