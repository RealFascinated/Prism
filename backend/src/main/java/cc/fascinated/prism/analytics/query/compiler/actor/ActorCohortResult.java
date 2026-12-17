package cc.fascinated.prism.analytics.query.compiler.actor;

import java.time.LocalDate;

/**
 * One cohort day, horizon and acquisition group. A {@code null} value is unavailable: the day is before the retained
 * history, the outcome day is not settled at the watermark, or the denominator is zero.
 *
 * @param day            the cohort day, or for churn the baseline day
 * @param horizon        the horizon in days
 * @param groupState     the group's state, as {@link ActorCohortCount#groupState()}
 * @param groupValue     the first-touch value of a {@code value} group, otherwise empty
 * @param cohortSize     actors whose first retained qualifying day is the day
 * @param retainedActors cohort members active exactly {@code horizon} days after the day
 * @param retention      retained actors divided by the cohort size, in [0, 1]
 * @param churn          baseline actors absent through the horizon divided by the baseline; only for the {@code all} group
 * @param provisional    whether the day is not yet settled at the watermark
 */
public record ActorCohortResult(LocalDate day, int horizon, String groupState, String groupValue, Long cohortSize,
	Long retainedActors, Double retention, Double churn, boolean provisional) {
}
