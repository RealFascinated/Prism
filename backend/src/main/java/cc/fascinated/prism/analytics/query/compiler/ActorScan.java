package cc.fascinated.prism.analytics.query.compiler;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Which rows a bound query reads and reports.
 *
 * @param scanFrom    the first day read: the later of the first backfilled day and the retained floor
 * @param relationEnd the day after the last day read, exclusive
 * @param completeEnd the first day read from raw events; days before it come from {@code actor_day}
 * @param firstDay    the first day reported
 * @param lastDay     the last day reported, after future suppression
 * @param receiptUntil the watermark every raw read is bounded by
 */
record ActorScan(LocalDate scanFrom, LocalDate relationEnd, LocalDate completeEnd, LocalDate firstDay,
	LocalDate lastDay, Instant receiptUntil) {
}
