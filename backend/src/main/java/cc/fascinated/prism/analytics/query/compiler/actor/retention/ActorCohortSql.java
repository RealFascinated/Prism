package cc.fascinated.prism.analytics.query.compiler.actor.retention;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorMetric;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.source.ActorRows;
import com.clickhouse.client.api.query.QuerySettings;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Builds the cohort statement. A cohort is the set of actors whose first retained qualifying day falls on one UTC day.
 * <p>
 * Every figure comes from the active days of one actor at a time: the day it entered, the horizons it returned on, and for
 * each active day how many horizons pass before the next one. The statement counts those items per first-touch value, and
 * the caller ranks the values and adds the counts up to the grid.
 */
public final class ActorCohortSql {

	/**
	 * How many items one day has. An item is {@code day * DAY_STRIDE + code}; with {@code n} horizons, code 0 is an actor that
	 * entered on the day, code {@code i} one that entered on it and was back at horizon number {@code i}, and code
	 * {@code n + 1 + c} one active on the day that the first {@code c} horizons pass for before it is active again.
	 */
	public static final int DAY_STRIDE = 1024;

	/** The state of an actor whose first touch of the dimension had a value. */
	public static final String VALUE = "value";

	/** The state of an actor that entered but whose first touch has not arrived, so its group is not known yet. */
	public static final String INCOMPLETE = "incomplete";

	/** The state of an actor whose first touch of the dimension had no value. */
	public static final String UNKNOWN = "unknown";

	/** The state of an actor that was never seen entering, so nothing can tell its group. */
	public static final String UNATTRIBUTED = "unattributed";

	/**
	 * Builds the cohort statement for a cohort plan.
	 * <p>
	 * A selected acquisition value narrows the actors before anything is counted, so cohorts, returns and churn all describe
	 * the same scoped population.
	 *
	 * @param plan     the cohort plan
	 * @param scan     the day bounds; cohorts run over {@code firstDay}..{@code lastDay}, outcomes are read up to
	 *                 the watermark
	 * @param settings the read guardrails the statement runs under
	 * @return the statement, with the {@code item}s and how many {@code actors} have each; with an acquisition dimension per
	 *     {@code state} and {@code value}
	 */
	public static ActorStatement statement(ActorPlan plan, ActorScan scan, QuerySettings settings) {
		boolean grouped = plan.acquisitionDimension() != null;
		ActorRows rows = new ActorRows(plan.place(), null).since("{fromDay:Date}").where(plan.segmentCondition())
			.days("days", plan.activeDays());
		String group = "";
		if (grouped) {
			rows.touch("touch", plan.acquisitionDimension()).entered("has_entered", "{lastDay:Date} + 1");
			String hasValue = ActorAcquisitionSql.hasValue("touch");
			group = "multiIf(" + hasValue + ", '" + VALUE + "', touch.1 = 1, '" + UNKNOWN + "', has_entered = 1, '" + INCOMPLETE
				+ "', '" + UNATTRIBUTED + "') AS state, " + ActorAcquisitionSql.value("touch") + " AS value, ";
		}
		String sql = "SELECT " + (grouped ? "state, value, " : "") + "item, count() AS actors FROM (SELECT " + group
			+ "arrayJoin(" + items(plan, scan) + ") AS item FROM (" + rows.sql() + ") WHERE notEmpty(days)" + selected(plan)
			+ ") GROUP BY " + (grouped ? "state, value, " : "") + "item";
		return new ActorStatement("cohorts", sql, ActorSql.parameters(plan, scan), settings);
	}

	private static String items(ActorPlan plan, ActorScan scan) {
		List<Integer> horizons = plan.horizonDays();
		long firstDay = scan.firstDay().toEpochDay();
		long lastDay = scan.lastDay().toEpochDay();
		String entry = "toUInt32(days[1]) * " + DAY_STRIDE;
		String entrant = "if(days[1] >= " + firstDay + " AND days[1] <= " + lastDay + ", arrayConcat([" + entry
			+ "], arrayMap(position -> " + entry + " + position, arrayFilter((position, horizon) -> has(days, days[1] + horizon), "
			+ "range(1, " + (horizons.size() + 1) + "), " + horizons + "))), [])";
		if (!plan.metrics().contains(ActorMetric.CHURN)) {
			return entrant;
		}
		String passed = horizons.stream().map((horizon) -> "(next_day - day > " + horizon + ")")
			.collect(Collectors.joining(" + "));
		return "arrayConcat(" + entrant + ", arrayFilter(item -> item >= " + firstDay * DAY_STRIDE + " AND item < "
			+ (lastDay + 1) * DAY_STRIDE + ", arrayMap((day, next_day) -> toUInt32(day) * " + DAY_STRIDE + " + "
			+ (horizons.size() + 1) + " + " + passed + ", days, arrayPushBack(arrayPopFront(days), 65535))))";
	}

	/**
	 * @return the condition that keeps the selected acquisition group: the actors with its value, or those without any
	 */
	private static String selected(ActorPlan plan) {
		if (plan.acquisitionValue() == null) {
			return "";
		}
		String hasValue = ActorAcquisitionSql.hasValue("touch");
		return plan.acquisitionValue().present() ? " AND " + hasValue + " AND touch.3 = {acquisitionValue:String}"
			: " AND NOT " + hasValue;
	}
}
