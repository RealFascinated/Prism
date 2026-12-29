package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.common.time.UtcDays;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Which rows a bound query reads and reports.
 *
 * @param scanFrom    the first day read: the first history day, or the day after the retention floor when retention
 *                     has cut into history (the floor day is partial and dropped)
 * @param relationEnd the day after the last day read, exclusive
 * @param firstDay    the first day reported
 * @param lastDay     the last day reported, after future suppression
 * @param receiptUntil the watermark every raw read is bounded by
 * @param pins which stored rows every read sees
 */
public record ActorScan(LocalDate scanFrom, LocalDate relationEnd, LocalDate firstDay, LocalDate lastDay,
	Instant receiptUntil, ActorPins pins) {

	/**
	 * @return the first day that is both read and reported
	 */
	public LocalDate firstReadDay() {
		return UtcDays.max(this.scanFrom, this.firstDay);
	}

	/**
	 * @return how many days are reported
	 */
	public int dayCount() {
		return (int) (this.lastDay.toEpochDay() - this.firstDay.toEpochDay() + 1);
	}
}
