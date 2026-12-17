package cc.fascinated.prism.analytics.query.compiler.actor;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * An inclusive range of UTC calendar days that a query reports on.
 *
 * @param firstDay the first day reported
 * @param lastDay  the last day reported, on or after {@code firstDay}
 */
public record ActorWindow(LocalDate firstDay, LocalDate lastDay) {

	/**
	 * @return how many days the window holds, both ends included
	 */
	public long dayCount() {
		return ChronoUnit.DAYS.between(this.firstDay, this.lastDay) + 1;
	}
}
