package cc.fascinated.prism.analytics.query.compiler;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * What the pinned snapshot of one actor kind can answer.
 * <p>
 * Ingest accepts events up to its maximum timestamp age late, so a day's membership is only final once that day and that
 * allowance have passed at the watermark. Days after {@link #settledThrough()} are reported as provisional, never as
 * final.
 *
 * @param receiptUntil   the exclusive receipt watermark the snapshot covers up to
 * @param historyFromDay the first UTC day the kind's history covers, or {@code null} before the first build
 * @param backfilled     whether every retained month of {@code actor_day} is backfilled
 * @param lateness       how late an event may still arrive, the ingest's maximum timestamp age
 */
public record ActorCoverage(Instant receiptUntil, LocalDate historyFromDay, boolean backfilled, Duration lateness) {

	/**
	 * Gives the last UTC day whose membership is settled at the watermark: the watermark must be at least the lateness
	 * allowance past the end of that day.
	 *
	 * @return the last settled day, which is before the day holding the watermark
	 */
	public LocalDate settledThrough() {
		LocalDate watermarkLessLateness = LocalDate.ofInstant(this.receiptUntil.minus(this.lateness), ZoneOffset.UTC);
		return watermarkLessLateness.minusDays(1);
	}

	/**
	 * @param day a UTC day
	 * @return whether the day's outcome is settled at the watermark
	 */
	public boolean settled(LocalDate day) {
		return !day.isAfter(this.settledThrough());
	}

	/**
	 * Tells whether a rolling window ending on a day lies entirely inside the retained history, so its count is not
	 * missing its earliest days.
	 *
	 * @param day        the last day of the rolling window
	 * @param windowDays the window length in days
	 * @return {@code true} when the window starts on or after the first day of history
	 */
	public boolean hasFullWindow(LocalDate day, int windowDays) {
		return !day.minusDays(windowDays - 1L).isBefore(this.historyFromDay);
	}
}
