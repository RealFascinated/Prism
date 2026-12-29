package cc.fascinated.prism.analytics.query.compiler.actor.retention;

import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

/**
 * The acquisition period a retention matrix row covers. A week starts on Monday, UTC; a month is a calendar month.
 */
public enum RetentionPeriod implements WireNamed {

	DAY("day"),
	WEEK("week"),
	MONTH("month");

	private final String wireName;

	RetentionPeriod(String wireName) {
		this.wireName = wireName;
	}

	@Override
	public String wireName() {
		return this.wireName;
	}

	/**
	 * @param day a day of a period
	 * @return the first day of it
	 */
	public LocalDate startOf(LocalDate day) {
		return switch (this) {
			case DAY -> day;
			case WEEK -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
			case MONTH -> day.withDayOfMonth(1);
		};
	}

	/**
	 * @param start the first day of a period
	 * @return the first day of the next one
	 */
	public LocalDate next(LocalDate start) {
		return switch (this) {
			case DAY -> start.plusDays(1);
			case WEEK -> start.plusWeeks(1);
			case MONTH -> start.plusMonths(1);
		};
	}
}
