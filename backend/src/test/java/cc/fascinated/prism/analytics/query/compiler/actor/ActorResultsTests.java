package cc.fascinated.prism.analytics.query.compiler.actor;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ActorResultsTests {

	private static final LocalDate HISTORY_FROM = LocalDate.parse("2025-12-01");
	private static final Duration LATENESS = Duration.ofDays(7);
	/** Settles every day up to 2026-01-24, since the watermark's day less lateness is 2026-01-25. */
	private static final Instant WATERMARK = Instant.parse("2026-02-01T00:00:00Z");
	private static final ActorCoverage COVERAGE = new ActorCoverage(WATERMARK, HISTORY_FROM, true, LATENESS, 1L, 1L);

	@Test
	void stickinessIsNullOnZeroMonthAndZeroDayIsAnObservedZero() {
		ActorDailyCounts counts = counts(Map.of(day("2026-01-01"), 2L), Map.of(day("2026-01-01"), 2L),
			Map.of(day("2026-01-01"), 2L));
		List<ActorDayResult> results = ActorResults.daily(scan("2025-12-01", "2026-01-01", "2026-01-02"), COVERAGE,
			counts);

		assertThat(results.getFirst().stickiness()).isEqualTo(1.0);
		assertThat(results.get(1).dau()).as("a day with no activity is an observed zero").isZero();
		assertThat(results.get(1).stickiness()).as("an empty month has no stickiness").isNull();
	}

	@Test
	void rollingWindowsReachingBeforeAnExpiredFloorAreNull() {
		ActorDailyCounts counts = counts(Map.of(day("2026-01-12"), 3L), Map.of(day("2026-01-12"), 3L),
			Map.of(day("2026-01-12"), 3L));
		ActorDayResult result = ActorResults.daily(scan("2026-01-10", "2026-01-12", "2026-01-12"), COVERAGE, counts)
			.getFirst();

		assertThat(result.dau()).isEqualTo(3);
		assertThat(result.wau()).as("the week starts before the retained history").isNull();
		assertThat(result.mau()).isNull();
		assertThat(result.stickiness()).isNull();
	}

	@Test
	void daysBeforeTheHistoryStartAreNullEvenWhenHistoryStartsTheScan() {
		ActorDailyCounts counts = counts(Map.of(), Map.of(), Map.of());
		ActorDayResult result = ActorResults.daily(scan("2025-12-01", "2025-11-30", "2025-11-30"), COVERAGE, counts)
			.getFirst();

		assertThat(result.dau()).isNull();
		assertThat(result.mau()).isNull();
	}

	@Test
	void daysAfterTheSettledEdgeStayValuedButProvisional() {
		ActorDailyCounts counts = counts(Map.of(day("2026-01-30"), 4L), Map.of(), Map.of());
		ActorDayResult result = ActorResults.daily(scan("2025-12-01", "2026-01-30", "2026-01-30"), COVERAGE, counts)
			.getFirst();

		assertThat(result.dau()).isEqualTo(4);
		assertThat(result.provisional()).isTrue();
	}

	@Test
	void returningEntriesAreTheEntriesThatAreNotAnActorsFirst() {
		ActorDailyCounts counts = counts(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
			Map.of(day("2026-01-02"), 3L), Map.of(day("2026-01-02"), 1L));
		ActorDayResult result = ActorResults.daily(scan("2025-12-01", "2026-01-02", "2026-01-02"), COVERAGE, counts)
			.getFirst();

		assertThat(result.newEntries()).isEqualTo(1);
		assertThat(result.returningEntries()).isEqualTo(2);
	}

	@Test
	void sevenDayOutcomeNeedsTheWholeOutcomeDayAndLatenessToPass() {
		ActorCohortCount sevenDaysOld = new ActorCohortCount(day("2026-01-01"), 7, "all", "", 2, 1, 2, 1);
		ActorCohortCount outcomeOnLatenessEdge = new ActorCohortCount(day("2026-01-17"), 7, "all", "", 2, 1, 2, 1);
		ActorCohortCount outcomePastEdge = new ActorCohortCount(day("2026-01-18"), 7, "all", "", 2, 1, 2, 1);
		List<ActorCohortResult> results = ActorResults.cohorts(scan("2025-12-01", "2026-01-01", "2026-01-18"),
			COVERAGE, List.of(sevenDaysOld, outcomeOnLatenessEdge, outcomePastEdge));

		assertThat(results.getFirst().retention()).isEqualTo(0.5);
		assertThat(results.getFirst().churn()).isEqualTo(0.5);
		assertThat(results.get(1).retention()).as("outcome day 01-24 is settled").isEqualTo(0.5);
		assertThat(results.get(2).retention()).as("outcome day 01-25 is not settled").isNull();
	}

	@Test
	void unsettledOutcomesAndZeroDenominatorsAreNullNotZero() {
		ActorCohortCount pending = new ActorCohortCount(day("2026-01-20"), 7, "all", "", 2, 1, 2, 1);
		ActorCohortCount empty = new ActorCohortCount(day("2026-01-03"), 7, "all", "", 0, 0, 0, 0);
		List<ActorCohortResult> results = ActorResults.cohorts(scan("2025-12-01", "2026-01-03", "2026-01-20"),
			COVERAGE, List.of(pending, empty));

		assertThat(results.getFirst().cohortSize()).isEqualTo(2);
		assertThat(results.getFirst().retention()).as("D7 of 01-20 lands on 01-27, not settled").isNull();
		assertThat(results.getFirst().churn()).isNull();
		assertThat(results.get(1).cohortSize()).as("an empty cohort is an observed zero").isZero();
		assertThat(results.get(1).retention()).as("zero denominator").isNull();
		assertThat(results.get(1).churn()).as("zero baseline").isNull();
	}

	@Test
	void cohortsBeforeTheRetainedHistoryAreUnavailable() {
		ActorCohortCount cell = new ActorCohortCount(day("2026-01-03"), 7, "all", "", 0, 0, 0, 0);
		ActorCohortResult result = ActorResults.cohorts(scan("2026-01-05", "2026-01-03", "2026-01-03"), COVERAGE,
			List.of(cell)).getFirst();

		assertThat(result.cohortSize()).isNull();
		assertThat(result.retention()).isNull();
	}

	@Test
	void wholeRangeRetentionIsOneReturnedOfTwoEntrants() {
		ActorWholeRangeRetention whole = ActorResults.wholeRange(scan("2026-01-01", "2026-01-01", "2026-01-31"), COVERAGE,
			List.of(cell("2026-01-01", 7, 2, 1)), 7);

		assertThat(whole.cohortSize()).isEqualTo(2);
		assertThat(whole.retainedActors()).isEqualTo(1);
		assertThat(whole.retention()).isEqualTo(0.5);
		assertThat(whole.immatureCohorts()).isZero();
		assertThat(whole.truncatedCohorts()).isZero();
	}

	@Test
	void wholeRangeWeighsEachEntrantEqually() {
		ActorWholeRangeRetention whole = ActorResults.wholeRange(scan("2026-01-01", "2026-01-01", "2026-01-31"), COVERAGE,
			List.of(cell("2026-01-01", 7, 1, 1), cell("2026-01-02", 7, 9, 0)), 7);

		assertThat(whole.cohortSize()).isEqualTo(10);
		assertThat(whole.retainedActors()).isEqualTo(1);
		assertThat(whole.retention()).as("1 of 10, not the mean of 100% and 0%").isEqualTo(0.1);
	}

	@Test
	void wholeRangeLeavesUnsettledCohortsOutAndCountsThem() {
		ActorWholeRangeRetention whole = ActorResults.wholeRange(scan("2026-01-01", "2026-01-01", "2026-01-31"), COVERAGE,
			List.of(cell("2026-01-17", 7, 2, 1), cell("2026-01-18", 7, 5, 5)), 7);

		assertThat(whole.cohortSize()).as("the 01-18 cohort's outcome day 01-25 is not settled").isEqualTo(2);
		assertThat(whole.retainedActors()).isEqualTo(1);
		assertThat(whole.retention()).isEqualTo(0.5);
		assertThat(whole.immatureCohorts()).isEqualTo(1);
	}

	@Test
	void wholeRangeCountsCohortsBeforeTheScanAsTruncated() {
		ActorWholeRangeRetention whole = ActorResults.wholeRange(scan("2026-01-05", "2026-01-05", "2026-01-31"), COVERAGE,
			List.of(cell("2026-01-03", 7, 3, 3), cell("2026-01-05", 7, 2, 1)), 7);

		assertThat(whole.cohortSize()).isEqualTo(2);
		assertThat(whole.truncatedCohorts()).isEqualTo(1);
	}

	@Test
	void wholeRangeWithNoMatureCohortIsNullNotZero() {
		ActorWholeRangeRetention whole = ActorResults.wholeRange(scan("2026-01-01", "2026-01-01", "2026-01-31"), COVERAGE,
			List.of(cell("2026-01-20", 7, 3, 1)), 7);

		assertThat(whole.cohortSize()).isNull();
		assertThat(whole.retainedActors()).isNull();
		assertThat(whole.retention()).isNull();
		assertThat(whole.immatureCohorts()).isEqualTo(1);
	}

	@Test
	void wholeRangeIgnoresOtherHorizons() {
		ActorWholeRangeRetention whole = ActorResults.wholeRange(scan("2026-01-01", "2026-01-01", "2026-01-31"), COVERAGE,
			List.of(cell("2026-01-01", 7, 2, 1), cell("2026-01-01", 14, 5, 5)), 7);

		assertThat(whole.cohortSize()).isEqualTo(2);
		assertThat(whole.retainedActors()).isEqualTo(1);
	}

	private static ActorCohortCount cell(String day, int horizon, long entrants, long returned) {
		return new ActorCohortCount(day(day), horizon, "all", "", entrants, returned, 0, 0);
	}

	private static ActorScan scan(String scanFrom, String firstDay, String lastDay) {
		return new ActorScan(day(scanFrom), day(lastDay).plusDays(1), day(scanFrom), day(firstDay), day(lastDay),
			WATERMARK, 1L, 1L);
	}

	private static ActorDailyCounts counts(Map<LocalDate, Long> dau, Map<LocalDate, Long> wau, Map<LocalDate, Long> mau) {
		return counts(dau, wau, mau, Map.of(), Map.of(), Map.of(), Map.of());
	}

	private static ActorDailyCounts counts(Map<LocalDate, Long> dau, Map<LocalDate, Long> wau, Map<LocalDate, Long> mau,
		Map<LocalDate, Long> newActors, Map<LocalDate, Long> returningActors, Map<LocalDate, Long> entriesTotal,
		Map<LocalDate, Long> newEntries) {
		return new ActorDailyCounts(dau, wau, mau, newActors, returningActors, entriesTotal, newEntries);
	}

	private static LocalDate day(String text) {
		return LocalDate.parse(text);
	}
}
