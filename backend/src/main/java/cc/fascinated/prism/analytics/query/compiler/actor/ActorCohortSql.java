package cc.fascinated.prism.analytics.query.compiler.actor;

import com.clickhouse.client.api.query.QuerySettings;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.time.temporal.ChronoUnit;
import java.util.stream.Collectors;

/**
 * Builds the cohort statement. A cohort is the set of actors whose first retained qualifying day falls on one UTC day.
 * For each cohort day, horizon and group the statement counts the cohort, the members active exactly {@code horizon}
 * days later, and the distinct actives of that day that stay absent for the whole horizon.
 * <p>
 * Without an acquisition dimension every cohort falls in one {@code all} group. With one, each entrant is counted once in
 * its original first-touch value, plus once in {@code all}; entrants with no entry state are {@code unattributed}, and
 * entrants whose expected entry state has not arrived are {@code incomplete}, which the caller must flag rather than
 * count.
 */
public final class ActorCohortSql {

	/** Stands in for "no later activity" in the next-active-day lookup; it is after every retained day. */
	private static final String NO_LATER_DAY = "toDate('2149-06-06')";

	/** The group that holds every resolved entrant, and the only group churn is reported for. */
	private static final String ALL_GROUP = "all";

	/**
	 * Builds the cohort statement for a cohort plan.
	 * <p>
	 * An entrant relation narrows the actors before anything is counted, so cohorts, returns and churn all describe the
	 * same scoped population. The caller builds it for the authorized project and kind; it must select one typed
	 * {@code actor_id} column.
	 *
	 * @param plan             the cohort plan
	 * @param scan             the day bounds; cohorts run over {@code firstDay}..{@code lastDay}, outcomes are read up to
	 *                         the watermark
	 * @param entrantRelation  a subquery selecting the scoped {@code actor_id}s, or {@code null} for every actor
	 * @param settings         the read guardrails the statement runs under
	 * @return the statement, with one row per cohort day, horizon and group
	 */
	public static ActorStatement statement(ActorPlan plan, ActorScan scan, String entrantRelation,
		QuerySettings settings) {
		String horizons = plan.horizonDays().stream().map(String::valueOf).collect(Collectors.joining(", "));
		long cohortDays = ChronoUnit.DAYS.between(scan.firstDay(), scan.lastDay()) + 1;
		Map<String, Object> parameters = new HashMap<>(ActorSql.parameters(plan, scan));
		String scope = entrantRelation == null ? "" : " WHERE actor_id IN (" + entrantRelation + ")";
		List<String> commonTables = new ArrayList<>();
		commonTables.add("membership_rows AS (" + ActorSql.membership(plan, scan) + ")");
		commonTables.add("actor_rows AS (SELECT actor_id, day FROM membership_rows" + scope + ")");
		commonTables.add("spans AS (SELECT actor_id, day, leadInFrame(day, 1, " + NO_LATER_DAY + ") "
			+ "OVER (PARTITION BY actor_id ORDER BY day ROWS BETWEEN CURRENT ROW AND UNBOUNDED FOLLOWING) AS next_day "
			+ "FROM actor_rows)");
		commonTables.add("firsts AS (SELECT actor_id, min(day) AS first_day FROM actor_rows GROUP BY actor_id)");
		commonTables.addAll(groupTables(plan, scan));
		String cohortWindow = "f.first_day >= {fromDay:Date} AND f.first_day <= {lastDay:Date}";
		String entrantsBase = plan.acquisitionDimension() == null
			? "SELECT actor_id, first_day, '" + ALL_GROUP + "' AS group_state, '' AS group_value FROM firsts AS f "
				+ "WHERE " + cohortWindow
			: "SELECT actor_id, first_day, group_state, group_value FROM labelled "
				+ "UNION ALL SELECT actor_id, first_day, '" + ALL_GROUP + "', '' FROM labelled "
				+ "WHERE group_state != 'incomplete'";
		String gridGroups = plan.acquisitionDimension() == null
			? "SELECT '" + ALL_GROUP + "' AS group_state, '' AS group_value"
			: "SELECT DISTINCT group_state, group_value FROM entrants_base";
		commonTables.add("entrants_base AS (" + entrantsBase + ")");
		commonTables.add("grid_groups AS (" + gridGroups + ")");
		commonTables.add("entrants AS (SELECT first_day AS cohort_day, group_state, group_value, count() AS entrants "
			+ "FROM entrants_base GROUP BY cohort_day, group_state, group_value)");
		commonTables.add("returned AS (SELECT b.first_day AS cohort_day, b.group_state AS group_state, "
			+ "b.group_value AS group_value, toUInt16(dateDiff('day', b.first_day, s.day)) AS horizon, "
			+ "count() AS returned_actors FROM spans AS s INNER JOIN entrants_base AS b ON s.actor_id = b.actor_id "
			+ "WHERE dateDiff('day', b.first_day, s.day) IN (" + horizons + ") "
			+ "GROUP BY cohort_day, group_state, group_value, horizon)");
		commonTables.add("churn AS (SELECT s.day AS cohort_day, toUInt16(h) AS horizon, count() AS baseline, "
			+ "countIf(s.next_day > s.day + h) AS churned FROM spans AS s ARRAY JOIN [" + horizons + "] AS h "
			+ "WHERE s.day >= {fromDay:Date} AND s.day <= {lastDay:Date} GROUP BY cohort_day, horizon)");
		String sql = "WITH " + String.join(", ", commonTables) + " "
			+ "SELECT grid.cohort_day AS cohort_day, grid.horizon AS horizon, grid.group_state AS group_state, "
			+ "grid.group_value AS group_value, ifNull(e.entrants, 0) AS entrants, "
			+ "ifNull(r.returned_actors, 0) AS returned_actors, "
			+ "if(grid.group_state = '" + ALL_GROUP + "', ifNull(c.baseline, 0), 0) AS baseline, "
			+ "if(grid.group_state = '" + ALL_GROUP + "', ifNull(c.churned, 0), 0) AS churned "
			+ "FROM (SELECT {fromDay:Date} + number AS cohort_day, toUInt16(h) AS horizon, "
			+ "g.group_state AS group_state, g.group_value AS group_value "
			+ "FROM numbers(" + cohortDays + ") ARRAY JOIN [" + horizons + "] AS h CROSS JOIN grid_groups AS g) AS grid "
			+ "LEFT JOIN entrants AS e ON e.cohort_day = grid.cohort_day AND e.group_state = grid.group_state "
			+ "AND e.group_value = grid.group_value "
			+ "LEFT JOIN returned AS r ON r.cohort_day = grid.cohort_day AND r.horizon = grid.horizon "
			+ "AND r.group_state = grid.group_state AND r.group_value = grid.group_value "
			+ "LEFT JOIN churn AS c ON c.cohort_day = grid.cohort_day AND c.horizon = grid.horizon "
			+ "ORDER BY cohort_day, horizon, group_state, group_value";
		return new ActorStatement("cohorts", sql, Map.copyOf(parameters), settings);
	}

	/**
	 * Builds the tables that classify each entrant by its first touch. The value groups are the most frequent values, up
	 * to {@link ActorAcquisitionSql#MAX_VALUE_GROUPS}; the rest fold into {@code other}. Nothing is built for an ungrouped
	 * cohort.
	 *
	 * @return the tables in dependency order, empty when the cohort is ungrouped
	 */
	private static List<String> groupTables(ActorPlan plan, ActorScan scan) {
		if (plan.acquisitionDimension() == null) {
			return List.of();
		}
		return List.of(
			"acquisition AS (" + ActorAcquisitionSql.relation(plan, scan) + ")",
			"expected_entry AS (" + ActorAcquisitionSql.entryExpected(plan) + ")",
			"entrant_states AS (SELECT f.actor_id AS actor_id, f.first_day AS first_day, "
				+ "multiIf(a.has_state = 1 AND a.present = 1, 'value', a.has_state = 1, 'unknown', "
				+ "e.expected = 1, 'incomplete', 'unattributed') AS raw_state, "
				+ "if(a.present = 1, a.value, '') AS raw_value "
				+ "FROM firsts AS f LEFT JOIN acquisition AS a ON a.actor_id = f.actor_id "
				+ "LEFT JOIN expected_entry AS e ON e.actor_id = f.actor_id "
				+ "WHERE f.first_day >= {fromDay:Date} AND f.first_day <= {lastDay:Date})",
			"value_counts AS (SELECT raw_value AS group_value, count() AS entrant_count FROM entrant_states "
				+ "WHERE raw_state = 'value' GROUP BY group_value "
				+ "ORDER BY entrant_count DESC, group_value LIMIT " + ActorAcquisitionSql.MAX_VALUE_GROUPS + ")",
			"labelled AS (SELECT s.actor_id AS actor_id, s.first_day AS first_day, "
				+ "multiIf(s.raw_state != 'value', s.raw_state, v.entrant_count > 0, 'value', 'other') AS group_state, "
				+ "if(s.raw_state = 'value' AND v.entrant_count > 0, s.raw_value, '') AS group_value "
				+ "FROM entrant_states AS s LEFT JOIN value_counts AS v ON v.group_value = s.raw_value)");
	}
}
