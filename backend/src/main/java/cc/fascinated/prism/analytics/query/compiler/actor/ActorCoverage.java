package cc.fascinated.prism.analytics.query.compiler.actor;

import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.common.time.UtcDays;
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
 * @param fenced         whether a maintenance job is replacing the stored history
 * @param lateness       how late an event may still arrive, the ingest's maximum timestamp age
 * @param pins           which stored rows every read sees
 */
public record ActorCoverage(Instant receiptUntil, LocalDate historyFromDay, boolean fenced, Duration lateness,
	ActorPins pins) {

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
	 * Finds the first day a query reads. What is stored begins at {@link ActorPins#floor()}; a retention that was just
	 * shortened applies at once, before the stored days are gone.
	 *
	 * @param retentionDays the project's retention in days
	 * @return the first UTC day that is complete and retained
	 */
	public LocalDate scanFrom(int retentionDays) {
		LocalDate retained = LocalDate.ofInstant(this.receiptUntil, ZoneOffset.UTC).minusDays(retentionDays - 1L);
		return UtcDays.max(UtcDays.max(this.historyFromDay, this.pins.floor()), retained);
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
