package cc.fascinated.prism.analytics.query.compiler.actor.retention;

import java.time.LocalDate;

/**
 * One grid cell of the cohort statement: a cohort day, horizon and acquisition group with its raw counts.
 *
 * @param day          the cohort day, or for churn the baseline day
 * @param horizon      the horizon in days
 * @param groupState   the group's state: {@code all}, {@code value}, {@code other}, {@code unattributed}, {@code unknown}
 *                     or {@code incomplete}
 * @param groupValue   the first-touch value of a {@code value} group, otherwise empty
 * @param entrants     actors whose first retained qualifying day is the day
 * @param returnedActors cohort members active exactly {@code horizon} days after the day
 * @param baseline     distinct actors active on the day; only reported for the {@code all} group
 * @param churned      baseline actors absent on every day through the horizon; only reported for the {@code all} group
 */
public record ActorCohortCount(LocalDate day, int horizon, String groupState, String groupValue, long entrants,
	long returnedActors, long baseline, long churned) {
}
