package cc.fascinated.prism.analytics.query.compiler;

import com.clickhouse.client.api.query.QuerySettings;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Builds the cohort statement. A cohort is the set of actors whose first retained qualifying day falls on one UTC day.
 * For each cohort day and horizon the statement counts the cohort, the members active exactly {@code horizon} days
 * later, and the distinct actives of that day that stay absent for the whole horizon.
 */
public final class ActorCohortSql {

	/** Stands in for "no later activity" in the next-active-day lookup; it is after every retained day. */
	private static final String NO_LATER_DAY = "toDate('2149-06-06')";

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
	 * @return the statement, with one row per cohort day and horizon
	 */
	static ActorStatement statement(ActorPlan plan, ActorScan scan, String entrantRelation, QuerySettings settings) {
		String horizons = plan.horizonDays().stream().map(String::valueOf).collect(Collectors.joining(", "));
		long cohortDays = plan.window().dayCount();
		Map<String, Object> parameters = ActorSql.parameters(plan, scan);
		String scope = entrantRelation == null ? "" : " WHERE actor_id IN (" + entrantRelation + ")";
		String sql = "WITH membership_rows AS (" + ActorSql.membership(plan, scan) + "), "
			+ "actor_rows AS (SELECT actor_id, day FROM membership_rows" + scope + "), "
			+ "spans AS (SELECT actor_id, day, leadInFrame(day, 1, " + NO_LATER_DAY + ") "
			+ "OVER (PARTITION BY actor_id ORDER BY day ROWS BETWEEN CURRENT ROW AND UNBOUNDED FOLLOWING) AS next_day "
			+ "FROM actor_rows), "
			+ "firsts AS (SELECT actor_id, min(day) AS first_day FROM actor_rows GROUP BY actor_id), "
			+ "entrants AS (SELECT first_day AS cohort_day, count() AS entrants FROM firsts "
			+ "WHERE first_day >= {fromDay:Date} AND first_day <= {lastDay:Date} GROUP BY cohort_day), "
			+ "returned AS (SELECT f.first_day AS cohort_day, toUInt16(dateDiff('day', f.first_day, s.day)) AS horizon, "
			+ "count() AS returned_actors FROM spans AS s INNER JOIN firsts AS f ON s.actor_id = f.actor_id "
			+ "WHERE f.first_day >= {fromDay:Date} AND f.first_day <= {lastDay:Date} "
			+ "AND dateDiff('day', f.first_day, s.day) IN (" + horizons + ") GROUP BY cohort_day, horizon), "
			+ "churn AS (SELECT s.day AS cohort_day, toUInt16(h) AS horizon, count() AS baseline, "
			+ "countIf(s.next_day > s.day + h) AS churned FROM spans AS s ARRAY JOIN [" + horizons + "] AS h "
			+ "WHERE s.day >= {fromDay:Date} AND s.day <= {lastDay:Date} GROUP BY cohort_day, horizon) "
			+ "SELECT grid.cohort_day AS cohort_day, grid.horizon AS horizon, ifNull(e.entrants, 0) AS entrants, "
			+ "ifNull(r.returned_actors, 0) AS returned_actors, ifNull(c.baseline, 0) AS baseline, "
			+ "ifNull(c.churned, 0) AS churned "
			+ "FROM (SELECT {fromDay:Date} + number AS cohort_day, toUInt16(h) AS horizon "
			+ "FROM numbers(" + cohortDays + ") ARRAY JOIN [" + horizons + "] AS h) AS grid "
			+ "LEFT JOIN entrants AS e ON e.cohort_day = grid.cohort_day "
			+ "LEFT JOIN returned AS r ON r.cohort_day = grid.cohort_day AND r.horizon = grid.horizon "
			+ "LEFT JOIN churn AS c ON c.cohort_day = grid.cohort_day AND c.horizon = grid.horizon "
			+ "ORDER BY cohort_day, horizon";
		return new ActorStatement("cohorts", sql, parameters, settings);
	}
}
