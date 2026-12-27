package cc.fascinated.prism.analytics.query.compiler.actor.daily;

import java.time.LocalDate;
import java.util.Map;

/**
 * Per-day counts read from the daily statements. A day missing from a map means the statement found no rows for it,
 * which is an observed zero; a {@code null} map means the statement was not run for the request.
 *
 * @param dau             distinct actors active on the day
 * @param wau             distinct actors active in the seven days ending on the day
 * @param mau             distinct actors active in the thirty days ending on the day
 * @param newActors       actors whose first retained qualifying day is the day
 * @param returningActors actors active on the day whose first retained qualifying day is earlier
 * @param entriesTotal    first-activity events on the day
 * @param newEntries      actors whose first first-activity event is on the day
 */
public record ActorDailyCounts(Map<LocalDate, Long> dau, Map<LocalDate, Long> wau, Map<LocalDate, Long> mau,
	Map<LocalDate, Long> newActors, Map<LocalDate, Long> returningActors, Map<LocalDate, Long> entriesTotal,
	Map<LocalDate, Long> newEntries) {
}
