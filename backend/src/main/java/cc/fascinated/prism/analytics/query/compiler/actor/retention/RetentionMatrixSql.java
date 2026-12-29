package cc.fascinated.prism.analytics.query.compiler.actor.retention;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.source.ActorRows;
import cc.fascinated.prism.analytics.query.compiler.actor.source.SessionFact;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the retention matrix and the average return interval statements.
 * <p>
 * A cohort is the set of actors whose first retained qualifying day falls in one acquisition period. The matrix statement
 * counts them by that day and by when they were active after it; the caller adds the counts up to periods and groups.
 */
public final class RetentionMatrixSql {

	/** The split and filter key that groups cohorts by how their first network session ended. */
	public static final String DROPPED_OFF = "dropped_off";

	/**
	 * How many codes one first day has. The statement returns {@code first_day * DAY_STRIDE + code}, where the code depends on
	 * the variant: for {@code EXACT} every offset the actor was active on, for {@code ROLLING} the last of them, and for
	 * {@code SURVIVAL} how many offsets in a row it was active from the first day on. Offsets past the horizon do not count.
	 */
	public static final int DAY_STRIDE = 1024;

	/** The state of an actor whose first touch of the split key had a value. */
	public static final String VALUE = "value";

	/** The state of an actor whose first touch of the split key had no value. */
	public static final String NONE = "none";

	/** The state of an actor without a first touch of the split key. */
	public static final String UNKNOWN = "unknown";

	/** A first network session that closed sooner than this, in milliseconds, means the actor dropped off. */
	public static final long DROPPED_OFF_MILLIS = 600_000L;

	/**
	 * The state of an actor's first session, classified like the early drop-off distribution: {@code unknown} when there is
	 * no session, its start was not seen or it is still running.
	 */
	private static final String DROPPED_STATE = "multiIf(empty(visit_flags) OR bitAnd(visit_flags[1], 5) != 0, 'unknown', "
		+ "visit_connected[1] < " + DROPPED_OFF_MILLIS + ", 'dropped', 'stayed')";

	/**
	 * Counts the cells a matrix would compute, which bounds the work before any read. A split on an acquisition key has its
	 * ranked values, {@code other}, {@code none} and {@code unknown} as groups; {@code dropped_off} has three states.
	 *
	 * @param spec        the validated request
	 * @param periodCount the complete periods the window holds
	 * @return periods times offsets times groups
	 */
	public static long cellCount(RetentionMatrixSpec spec, long periodCount) {
		long groupCount;
		if (spec.split() == null) {
			groupCount = 1;
		} else if (DROPPED_OFF.equals(spec.split())) {
			groupCount = 3;
		} else {
			groupCount = ActorAcquisitionSql.MAX_VALUE_GROUPS + 3L;
		}
		return periodCount * (spec.horizonDays() + 1L) * groupCount;
	}

	/**
	 * Builds the matrix statement for a validated spec. An actor is counted once per item.
	 *
	 * @param plan         the plan, which carries the kind, names and project
	 * @param scan         the day bounds and the pinned revision
	 * @param spec         the validated matrix request
	 * @param periodStarts the complete acquisition periods to report, ascending and not empty
	 * @param settings     the read guardrails
	 * @return the statement, with the {@code item}s and how many {@code actors} have each, per {@code state} and
	 *     {@code value} of the split
	 */
	public static ActorStatement matrix(ActorPlan plan, ActorScan scan, RetentionMatrixSpec spec, List<LocalDate> periodStarts,
		QuerySettings settings) {
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		ActorRows rows = new ActorRows(plan.place(), plan.streamId())
			.since("toDate(" + periodStarts.getFirst().toEpochDay() + ")").days("days", plan.activeDays());
		StringBuilder conditions = new StringBuilder();
		boolean sessionsNeeded = DROPPED_OFF.equals(spec.split());
		for (int index = 0; index < spec.filters().size(); index++) {
			RetentionFilter filter = spec.filters().get(index);
			String parameter = "{filterValue" + index + ":String}";
			parameters.put("filterValue" + index, filter.value());
			if (DROPPED_OFF.equals(filter.key())) {
				sessionsNeeded = true;
				conditions.append(" AND ").append(DROPPED_STATE).append(" = ").append(parameter);
				continue;
			}
			String touch = "filter_touch_" + index;
			rows.touch(touch, filter.key());
			conditions.append(" AND ").append(ActorAcquisitionSql.hasValue(touch)).append(" AND ").append(touch).append(".3 = ")
				.append(parameter);
		}
		if (sessionsNeeded) {
			rows.sessions("visit_flags", SessionFact.FLAGS, "{scanFromMs:Int64}", "{reportToMs:Int64}")
				.sessions("visit_connected", SessionFact.CONNECTED_MS, "{scanFromMs:Int64}", "{reportToMs:Int64}");
		}
		String state = "''";
		String value = "''";
		if (DROPPED_OFF.equals(spec.split())) {
			state = DROPPED_STATE;
		} else if (spec.split() != null) {
			rows.touch("touch", spec.split());
			state = "multiIf(touch.1 = 0, '" + UNKNOWN + "', touch.2 = 0, '" + NONE + "', '" + VALUE + "')";
			value = ActorAcquisitionSql.value("touch");
		}
		String sql = "SELECT state, value, item, count() AS actors FROM (SELECT " + state + " AS state, " + value
			+ " AS value, toUInt32(days[1]) * " + DAY_STRIDE + " + " + code(spec) + " AS item FROM (" + rows.sql()
			+ ") WHERE notEmpty(days) AND days[1] >= " + periodStarts.getFirst().toEpochDay() + " AND days[1] < "
			+ spec.period().next(periodStarts.getLast()).toEpochDay() + conditions + ") GROUP BY state, value, item";
		return new ActorStatement("retention_matrix", sql, Map.copyOf(parameters), settings);
	}

	private static String code(RetentionMatrixSpec spec) {
		String offsets = "arrayFilter(day_offset -> day_offset <= " + spec.horizonDays()
			+ ", arrayMap(day -> day - days[1], days))";
		return switch (spec.variant()) {
			case EXACT -> "arrayJoin(" + offsets + ")";
			case ROLLING -> offsets + "[-1]";
			case SURVIVAL -> "arrayCount((day_offset, position) -> day_offset = position - 1, " + offsets + ", arrayEnumerate("
				+ offsets + "))";
		};
	}

	/**
	 * Builds the average return interval statement: for every actor with at least two active days in the window, the mean
	 * of the gaps between consecutive active days, averaged equally across those actors. The gap is counted in days; the
	 * caller converts it to milliseconds.
	 *
	 * @param plan     the plan, which carries the kind and names
	 * @param scan     the day bounds and the pinned revision
	 * @param settings the read guardrails
	 * @return the statement, with one row of {@code returning_actors} and {@code mean_gap_days}, the latter null when no
	 *         actor returned
	 */
	public static ActorStatement returnInterval(ActorPlan plan, ActorScan scan, QuerySettings settings) {
		String sql = "SELECT toInt64(count()) AS returning_actors, if(count() = 0, NULL, avg(mean_gap_days)) AS mean_gap_days "
			+ "FROM (SELECT arrayFilter(day -> day >= toUInt16({fromDay:Date}) AND day <= toUInt16({lastDay:Date}), days) "
			+ "AS active, (toInt64(active[-1]) - toInt64(active[1])) / (length(active) - 1) AS mean_gap_days FROM ("
			+ new ActorRows(plan.place(), null).since("{fromDay:Date}").days("days", plan.activeDays()).sql()
			+ ") WHERE length(active) >= 2)";
		return new ActorStatement("return_interval", sql, ActorSql.parameters(plan, scan), settings);
	}
}
