package cc.fascinated.prism.analytics.query.compiler.actor;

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
 * @param publishedRevision the revision every session read is pinned to
 * @param publishedRulesRevision the rules revision every first-touch read is pinned to
 */
public record ActorCoverage(Instant receiptUntil, LocalDate historyFromDay, boolean backfilled, Duration lateness,
	long publishedRevision, long publishedRulesRevision) {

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
	 * @return the first day whose outcome is not yet settled at the watermark; days from here on are provisional
	 */
	public LocalDate provisionalFrom() {
		return this.settledThrough().plusDays(1);
	}
}
