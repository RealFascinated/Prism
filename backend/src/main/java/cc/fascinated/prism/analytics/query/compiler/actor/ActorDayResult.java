package cc.fascinated.prism.analytics.query.compiler.actor;

import java.time.LocalDate;

/**
 * One day of a daily actor query. A {@code null} value means the metric was not requested or cannot be known for the day,
 * for example a rolling window that reaches before the retained history; a zero is always an observed zero.
 *
 * @param day               the UTC day
 * @param dau               distinct actors active on the day
 * @param wau               distinct actors active in the seven days ending on the day
 * @param mau               distinct actors active in the thirty days ending on the day
 * @param stickiness        DAU divided by MAU, in [0, 1]; {@code null} when MAU is zero
 * @param newActors         actors first seen on the day
 * @param returningActors   actors active on the day who were seen on an earlier day
 * @param newEntries        actors whose first first-activity event is on the day
 * @param returningEntries  first-activity events on the day that are not an actor's first
 * @param provisional       whether the day is not yet settled at the watermark, so late events may still change it
 */
public record ActorDayResult(LocalDate day, Long dau, Long wau, Long mau, Double stickiness, Long newActors,
	Long returningActors, Long newEntries, Long returningEntries, boolean provisional) {
}
