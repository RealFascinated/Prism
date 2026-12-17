package cc.fascinated.prism.analytics.query.compiler.actor;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Which rows a bound query reads and reports.
 *
 * @param scanFrom    the first day read: the first history day, or the day after the retention floor when retention
 *                     has cut into history (the floor day is partial and dropped)
 * @param relationEnd the day after the last day read, exclusive
 * @param completeEnd the first day read from raw events; days before it come from {@code actor_day}
 * @param firstDay    the first day reported
 * @param lastDay     the last day reported, after future suppression
 * @param receiptUntil the watermark every raw read is bounded by
 * @param publishedRevision the revision every session read is pinned to
 * @param publishedRulesRevision the rules revision every first-touch read is pinned to
 */
public record ActorScan(LocalDate scanFrom, LocalDate relationEnd, LocalDate completeEnd, LocalDate firstDay,
	LocalDate lastDay, Instant receiptUntil, long publishedRevision, long publishedRulesRevision) {
}
