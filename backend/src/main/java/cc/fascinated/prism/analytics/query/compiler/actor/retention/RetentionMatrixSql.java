package cc.fascinated.prism.analytics.query.compiler.actor.retention;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorStatement;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.session.ActorSessionSql;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the retention matrix and the average return interval statements.
 * <p>
 * A cohort is the set of actors whose first retained qualifying day falls in one acquisition period. For each actor the
 * statement records the offsets from 0 to the horizon on which the actor was active, then classifies every offset as
 * returned, lost (its window has settled without a return) or pending (its window is still open). The matrix statement
 * returns one row per period, group and offset, so the counts are summed in ClickHouse and the caller only shapes them.
 */
public final class RetentionMatrixSql {

	/** The split and filter key that groups cohorts by how their first network session ended. */
	public static final String DROPPED_OFF = "dropped_off";

	/** A first network session that closed sooner than this, in milliseconds, means the actor dropped off. */
	public static final long DROPPED_OFF_MILLIS = 600_000L;

	/** The most value groups a split reports before the rest fold into {@code other}. */
	private static final int MAX_VALUE_GROUPS = ActorAcquisitionSql.MAX_VALUE_GROUPS;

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
			groupCount = MAX_VALUE_GROUPS + 3L;
		}
		return periodCount * (spec.horizonDays() + 1L) * groupCount;
	}

	/**
	 * Builds the matrix statement for a validated spec. Its rows carry the returned, lost and pending counts for every
	 * period, group and offset. A group appears only when it has at least one cohort member in a reported period.
	 * <p>
	 * Each acquisition key the split or a filter names joins its first-touch relation once, so an actor is counted once per
	 * group. An outcome still open at the watermark stays pending, which the caller reports as a null fraction.
	 *
	 * @param plan           the plan, which carries the kind, names and project
	 * @param scan           the day bounds and the pinned revision
	 * @param spec           the validated matrix request
	 * @param periodStarts   the complete acquisition periods to report, ascending and not empty
	 * @param latenessMillis how late an event may still arrive; an offset settles only after this allowance
	 * @param settings       the read guardrails
	 * @return the statement
	 */
	public static ActorStatement matrix(ActorPlan plan, ActorScan scan, RetentionMatrixSpec spec,
		List<LocalDate> periodStarts, long latenessMillis, QuerySettings settings) {
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		List<String> acquisitionKeys = new ArrayList<>();
		if (spec.split() != null && !DROPPED_OFF.equals(spec.split())) {
			acquisitionKeys.add(spec.split());
		}
		boolean sessionsNeeded = DROPPED_OFF.equals(spec.split());
		List<String> filterConditions = new ArrayList<>();
		for (int index = 0; index < spec.filters().size(); index++) {
			RetentionFilter filter = spec.filters().get(index);
			String parameter = "filterValue" + index;
			parameters.put(parameter, filter.value());
			if (DROPPED_OFF.equals(filter.key())) {
				sessionsNeeded = true;
				filterConditions.add(droppedState() + " = {" + parameter + ":String}");
				continue;
			}
			if (!acquisitionKeys.contains(filter.key())) {
				acquisitionKeys.add(filter.key());
			}
			String relation = "q" + acquisitionKeys.indexOf(filter.key());
			filterConditions.add(relation + ".has_state = 1 AND " + relation + ".present = 1 AND " + relation
				+ ".value = {" + parameter + ":String}");
		}

		List<String> tables = new ArrayList<>();
		tables.add("membership_rows AS (" + ActorSql.membership(plan) + ")");
		tables.add("actor_days AS (SELECT actor_id, min(day) AS first_day, groupArray(day) AS days "
			+ "FROM membership_rows GROUP BY actor_id HAVING " + cohortRange(spec, periodStarts) + ")");
		for (int keyIndex = 0; keyIndex < acquisitionKeys.size(); keyIndex++) {
			tables.add("acq_" + keyIndex + " AS (" + ActorAcquisitionSql.relation(acquisitionKeys.get(keyIndex)) + ")");
		}
		if (sessionsNeeded) {
			tables.add(ActorSessionSql.versions(plan, "scanFromMs", "reportToMs",
				List.of("stream_id", "incomplete", "left_censored", "close_reason", ActorSessionSql.CONNECTED_MS)));
			tables.add("session_first AS (SELECT actor_id, "
				+ "argMin(toUInt8(left_censored = 0 AND incomplete = 0 AND close_reason NOT IN ('open', 'pending')), "
				+ "(start_ms, stream_id)) AS first_settled, "
				+ "argMin(connected_ms, (start_ms, stream_id)) AS first_length_ms FROM visible_sessions GROUP BY actor_id)");
		}
		tables.add(cohortBase(spec, acquisitionKeys, sessionsNeeded, filterConditions));
		tables.addAll(groupTables(spec, acquisitionKeys));
		tables.addAll(outcomeTables(spec, latenessMillis));

		String sql = "WITH " + String.join(", ", tables) + " "
			+ "SELECT period_start, group_state, group_value, toInt64(day_offset) AS day_offset, entrants, "
			+ "toInt64(returned_flag) AS returned_actors, lost_flag AS lost_actors, pending_flag AS pending_actors "
			+ "FROM totals ARRAY JOIN returned AS returned_flag, lost AS lost_flag, pending AS pending_flag, "
			+ "range(" + (spec.horizonDays() + 1) + ") AS day_offset "
			+ "ORDER BY period_start, group_state, group_value, day_offset";
		return new ActorStatement("retention_matrix", sql, Map.copyOf(parameters), settings);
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
		String sql = "WITH membership_rows AS (" + ActorSql.membership(plan) + ") "
			+ "SELECT toInt64(count()) AS returning_actors, if(count() = 0, NULL, avg(mean_gap_days)) AS mean_gap_days FROM ("
			+ "SELECT actor_id, arrayAvg(arraySlice(arrayDifference(arraySort(groupArray(toInt64(day)))), 2)) "
			+ "AS mean_gap_days FROM membership_rows WHERE day >= {fromDay:Date} AND day <= {lastDay:Date} "
			+ "GROUP BY actor_id HAVING uniqExact(day) >= 2)";
		return new ActorStatement("return_interval", sql, Map.copyOf(ActorSql.parameters(plan, scan)), settings);
	}

	/**
	 * Builds the cohort base: each actor with a first day in a reported period, joined to the first-touch and
	 * first-session state its split and filters read.
	 */
	private static String cohortBase(RetentionMatrixSpec spec, List<String> acquisitionKeys, boolean sessionsNeeded,
		List<String> filterConditions) {
		List<String> columns = new ArrayList<>();
		columns.add("a.actor_id AS actor_id");
		columns.add("a.first_day AS first_day");
		columns.add("a.days AS days");
		columns.add(periodExpression(spec) + " AS period_start");
		String joins = "";
		for (int keyIndex = 0; keyIndex < acquisitionKeys.size(); keyIndex++) {
			columns.add("q" + keyIndex + ".has_state AS has_state_" + keyIndex);
			columns.add("q" + keyIndex + ".present AS present_" + keyIndex);
			columns.add("q" + keyIndex + ".value AS value_" + keyIndex);
			joins += " LEFT JOIN acq_" + keyIndex + " AS q" + keyIndex + " ON q" + keyIndex + ".actor_id = a.actor_id";
		}
		if (sessionsNeeded) {
			columns.add(droppedState() + " AS dropped_state");
			joins += " LEFT JOIN session_first AS sf ON sf.actor_id = a.actor_id";
		}
		String filter = filterConditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", filterConditions);
		return "cohort_base AS (SELECT " + String.join(", ", columns) + " FROM actor_days AS a" + joins + filter + ")";
	}

	/**
	 * @return the period column of a cohort: the first day, the Monday that starts its week, or the first of its month
	 */
	private static String periodExpression(RetentionMatrixSpec spec) {
		return switch (spec.period()) {
			case DAY -> "a.first_day";
			case WEEK -> "toStartOfWeek(a.first_day, 1)";
			case MONTH -> "toStartOfMonth(a.first_day)";
		};
	}

	/**
	 * @return the dropped-off state of a cohort actor from its first network session, classified like the early drop-off
	 *         distribution: {@code dropped} when its connected length is under {@link #DROPPED_OFF_MILLIS}, {@code stayed}
	 *         when it is longer, and {@code unknown} when there is no session or the first one is left-censored,
	 *         incomplete or not closed
	 */
	private static String droppedState() {
		return "multiIf(sf.first_settled = 0, 'unknown', sf.first_length_ms < " + DROPPED_OFF_MILLIS
			+ ", 'dropped', 'stayed')";
	}

	/**
	 * Builds the group of every cohort actor. A split on an acquisition key ranks the values with enough entrants, the
	 * rest fold into {@code other}, and an actor with no first-touch row is {@code unknown}.
	 *
	 * @return the tables {@code grouped} and, for an acquisition split, {@code top_values}
	 */
	private static List<String> groupTables(RetentionMatrixSpec spec, List<String> acquisitionKeys) {
		String split = spec.split();
		if (split == null) {
			return List.of("grouped AS (SELECT actor_id, first_day, days, period_start, "
				+ "'all' AS group_state, '' AS group_value FROM cohort_base)");
		}
		if (DROPPED_OFF.equals(split)) {
			return List.of("grouped AS (SELECT actor_id, first_day, days, period_start, "
				+ "dropped_state AS group_state, '' AS group_value FROM cohort_base)");
		}
		int keyIndex = acquisitionKeys.indexOf(split);
		String hasState = "has_state_" + keyIndex;
		String present = "present_" + keyIndex;
		String value = "value_" + keyIndex;
		return List.of(
			"valued AS (SELECT *, dense_rank() OVER (ORDER BY candidate_value IS NULL, value_count DESC, candidate_value ASC) "
				+ "AS value_rank FROM (SELECT *, count() OVER (PARTITION BY candidate_value) AS value_count FROM ("
				+ "SELECT *, if(" + hasState + " = 1 AND " + present + " = 1, " + value + ", NULL) AS candidate_value "
				+ "FROM cohort_base)))",
			"grouped AS (SELECT actor_id, first_day, days, period_start, "
				+ "multiIf(" + hasState + " = 0, 'unknown', " + present + " = 0, 'none', is_top = 1, 'value', 'other') "
				+ "AS group_state, if(" + hasState + " = 1 AND " + present + " = 1 AND is_top = 1, " + value
				+ ", '') AS group_value FROM (SELECT *, toUInt8(candidate_value IS NOT NULL AND value_count >= "
				+ spec.minimumCohort() + " AND value_rank <= " + MAX_VALUE_GROUPS + ") AS is_top FROM valued))");
	}

	/**
	 * Builds the per-actor outcome arrays, one entry per offset from 0 to the horizon. An offset is returned when the actor
	 * meets the variant's rule. Otherwise it is lost when its window has settled, and pending while it is still open.
	 * <p>
	 * {@code exact} and {@code survival} settle at their own offset. {@code rolling} needs every day through the horizon, so
	 * it settles at the horizon. Each step is its own table so no lambda is nested inside another.
	 *
	 * @return the tables {@code offset_rows}, {@code per_day}, {@code cells} and {@code totals}, the last with one row per period and group
	 */
	private static List<String> outcomeTables(RetentionMatrixSpec spec, long latenessMillis) {
		int horizon = spec.horizonDays();
		String range = "range(" + (horizon + 1) + ")";
		String settleOffset = spec.variant() == RetentionVariant.ROLLING ? "toInt64(" + horizon + ")" : "toInt64(k)";
		String returned = switch (spec.variant()) {
			case EXACT -> "arrayMap(k -> toUInt8(has(offsets, k)), " + range + ")";
			case ROLLING -> "arrayMap(k -> toUInt8(k <= last_offset), " + range + ")";
			case SURVIVAL -> "arrayMap(k -> toUInt8(k < if(first_gap = 0, " + (horizon + 1) + ", first_gap - 1)), " + range + ")";
		};
		String settled = "toUInt8((toInt64(first_day) + " + settleOffset + " + 1) * " + ActorSql.DAY_MILLIS + " + " + latenessMillis
			+ " <= {receiptMs:Int64})";
		return List.of(
			"offset_rows AS (SELECT period_start, group_state, group_value, first_day, "
				+ "arrayFilter(x -> x <= " + horizon + ", arrayMap(d -> toUInt64(dateDiff('day', first_day, d)), days)) "
				+ "AS offsets, arrayMax(offsets) AS last_offset, "
				+ "arrayFirstIndex(k -> NOT has(offsets, k), " + range + ") AS first_gap FROM grouped)",
			"per_day AS (SELECT period_start, group_state, group_value, first_day, count() AS entrants, "
				+ "sumForEach(" + returned + ") AS returned FROM offset_rows "
				+ "GROUP BY period_start, group_state, group_value, first_day)",
			"cells AS (SELECT period_start, group_state, group_value, entrants, returned, "
				+ "arrayMap((returned_count, k) -> if(" + settled + " = 1, toInt64(entrants) - toInt64(returned_count), "
				+ "toInt64(0)), returned, " + range + ") AS lost, "
				+ "arrayMap((returned_count, k) -> if(" + settled + " = 1, toInt64(0), toInt64(entrants) "
				+ "- toInt64(returned_count)), returned, " + range + ") AS pending FROM per_day)",
			"totals AS (SELECT period_start, group_state, group_value, toInt64(sum(entrants)) AS entrants, "
				+ "sumForEach(returned) AS returned, sumForEach(lost) AS lost, sumForEach(pending) AS pending FROM cells "
				+ "GROUP BY period_start, group_state, group_value)");
	}

	/**
	 * @return the predicate on an actor's first retained day that keeps the actors whose first day falls in a reported
	 *         period; the periods are consecutive, so the first and the end of the last bound them all
	 */
	private static String cohortRange(RetentionMatrixSpec spec, List<LocalDate> periodStarts) {
		LocalDate first = periodStarts.getFirst();
		LocalDate last = periodStarts.getLast();
		LocalDate end = switch (spec.period()) {
			case DAY -> last.plusDays(1);
			case WEEK -> last.plusWeeks(1);
			case MONTH -> last.plusMonths(1);
		};
		return "min(day) >= toDate(" + ClickHouseSql.literal(first.toString()) + ") AND min(day) < toDate("
			+ ClickHouseSql.literal(end.toString()) + ")";
	}
}
