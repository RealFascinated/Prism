package cc.fascinated.prism.analytics.query.compiler.actor;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Turns the raw statement rows into the reported values, and decides where a value must be null rather than zero.
 * <p>
 * A value is null when it cannot be known: the day or the rolling window starts before the retained history, the
 * outcome day is not settled at the watermark, or a ratio's denominator is zero. An observed zero stays zero. Days
 * not yet settled are returned with {@code provisional} set, since late events may still change them.
 */
public final class ActorResults {

	/** Length of the weekly rolling window, in days. */
	private static final int WEEK_DAYS = 7;

	/** Length of the monthly rolling window, in days. */
	private static final int MONTH_DAYS = 30;

	/** The group that holds every resolved entrant; churn is only reported for it. */
	private static final String ALL_GROUP = "all";

	/**
	 * Builds one result per UTC day from {@code scan.firstDay()} through {@code scan.lastDay()}.
	 *
	 * @param scan     the bound day range, whose start is the first day of retained history
	 * @param coverage the snapshot's settlement and history start
	 * @param counts   the daily statements' counts; a {@code null} map leaves its values null
	 * @return the daily results, ascending by day
	 */
	public static List<ActorDayResult> daily(ActorScan scan, ActorCoverage coverage, ActorDailyCounts counts) {
		List<ActorDayResult> results = new ArrayList<>();
		for (LocalDate day = scan.firstDay(); !day.isAfter(scan.lastDay()); day = day.plusDays(1)) {
			boolean observed = !day.isBefore(scan.scanFrom());
			Long dau = count(counts.dau(), day, observed);
			Long wau = count(counts.wau(), day, rollingComplete(day, WEEK_DAYS, scan, coverage));
			Long mau = count(counts.mau(), day, rollingComplete(day, MONTH_DAYS, scan, coverage));
			Double stickiness = dau == null || mau == null || mau == 0 ? null : (double) dau / mau;
			Long entries = count(counts.entriesTotal(), day, observed);
			Long newEntries = count(counts.newEntries(), day, observed);
			Long returningEntries = entries == null || newEntries == null ? null : entries - newEntries;
			results.add(new ActorDayResult(day, dau, wau, mau, stickiness,
				count(counts.newActors(), day, observed), count(counts.returningActors(), day, observed),
				newEntries, returningEntries, !coverage.settled(day)));
		}
		return results;
	}

	/**
	 * Builds one result per cohort grid cell.
	 *
	 * @param scan     the bound day range; cohort days before its start are outside the retained history
	 * @param coverage the snapshot's settlement; an outcome is only reported once its day is settled
	 * @param cells    the grid cells the cohort statement returned
	 * @return the cohort results, in the order of {@code cells}
	 */
	public static List<ActorCohortResult> cohorts(ActorScan scan, ActorCoverage coverage, List<ActorCohortCount> cells) {
		List<ActorCohortResult> results = new ArrayList<>();
		for (ActorCohortCount cell : cells) {
			LocalDate day = cell.day();
			boolean observed = !day.isBefore(scan.scanFrom());
			boolean outcomeSettled = coverage.settled(day.plusDays(cell.horizon()));
			Long cohortSize = observed ? cell.entrants() : null;
			Long retained = observed && outcomeSettled ? cell.returnedActors() : null;
			Double retention = retained == null || cell.entrants() == 0 ? null : (double) retained / cell.entrants();
			boolean allGroup = ALL_GROUP.equals(cell.groupState());
			Double churn = allGroup && observed && outcomeSettled && cell.baseline() > 0
				? (double) cell.churned() / cell.baseline()
				: null;
			results.add(new ActorCohortResult(day, cell.horizon(), cell.groupState(), cell.groupValue(), cohortSize,
				retained, retention, churn, !coverage.settled(day)));
		}
		return results;
	}

	/**
	 * Reports the whole-window size and retention at one horizon. The size counts the entrants of every cohort the retained
	 * history covers, so a young cohort still shows its group size. Retention is the summed returned actors over the summed
	 * entrants of the cohorts whose outcome is settled: a cohort's outcome is pending until its horizon and the lateness
	 * allowance have passed. Averaging the daily ratios would weight a small cohort like a large one, so the sums are
	 * divided instead. Immature and truncated cohorts are counted, not silently dropped.
	 *
	 * @param scan     the bound day range; cohorts before its start are outside the retained history
	 * @param coverage the snapshot's settlement
	 * @param cells    the cohort grid cells of one group
	 * @param horizon  the horizon in days to report
	 * @return the whole-window size, and the retention with null values when no cohort is mature
	 */
	public static ActorWholeRangeRetention wholeRange(ActorScan scan, ActorCoverage coverage, List<ActorCohortCount> cells,
		int horizon) {
		boolean anyCohort = false;
		long entrants = 0;
		long matureEntrants = 0;
		long returned = 0;
		long immature = 0;
		long truncated = 0;
		for (ActorCohortCount cell : cells) {
			if (cell.horizon() != horizon) {
				continue;
			}
			if (cell.day().isBefore(scan.scanFrom())) {
				truncated++;
				continue;
			}
			anyCohort = true;
			entrants += cell.entrants();
			if (!coverage.settled(cell.day().plusDays(horizon))) {
				immature++;
			} else {
				matureEntrants += cell.entrants();
				returned += cell.returnedActors();
			}
		}
		boolean mature = matureEntrants > 0;
		return new ActorWholeRangeRetention(horizon, anyCohort ? entrants : null, mature ? returned : null,
			mature ? (double) returned / matureEntrants : null, immature, truncated);
	}

	/**
	 * Tells whether a rolling window ending on {@code day} holds every active day it should. Days before the retained
	 * history start are missing, unless the history starts at the scan's start: then nothing exists before it.
	 */
	private static boolean rollingComplete(LocalDate day, int windowDays, ActorScan scan, ActorCoverage coverage) {
		if (day.isBefore(scan.scanFrom())) {
			return false;
		}
		LocalDate windowStart = day.minusDays(windowDays - 1L);
		return !windowStart.isBefore(scan.scanFrom()) || scan.scanFrom().equals(coverage.historyFromDay());
	}

	/**
	 * @return the day's count, {@code null} when the statement was not run or the day is unavailable, otherwise the
	 *         count with a missing day read as an observed zero
	 */
	private static Long count(Map<LocalDate, Long> counts, LocalDate day, boolean available) {
		if (counts == null || !available) {
			return null;
		}
		return counts.getOrDefault(day, 0L);
	}
}
