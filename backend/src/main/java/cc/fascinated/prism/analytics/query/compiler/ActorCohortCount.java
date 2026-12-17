package cc.fascinated.prism.analytics.query.compiler;

import java.time.LocalDate;

/**
 * One grid cell of the cohort statement: a cohort day and horizon with its raw counts.
 *
 * @param day          the cohort day, or for churn the baseline day
 * @param horizon      the horizon in days
 * @param entrants     actors whose first retained qualifying day is the day
 * @param returnedActors cohort members active exactly {@code horizon} days after the day
 * @param baseline     distinct actors active on the day
 * @param churned      baseline actors absent on every day through the horizon
 */
record ActorCohortCount(LocalDate day, int horizon, long entrants, long returnedActors, long baseline, long churned) {
}
