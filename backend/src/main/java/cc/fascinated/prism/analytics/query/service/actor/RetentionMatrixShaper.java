package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.query.compiler.actor.retention.RetentionMatrixSpec;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.RetentionPeriod;
import cc.fascinated.prism.analytics.query.dto.retention.CohortMatrix;
import cc.fascinated.prism.analytics.query.dto.retention.CohortMatrixCell;
import cc.fascinated.prism.analytics.query.dto.retention.CohortMatrixRow;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Turns the matrix rows of ClickHouse into the response: one row per acquisition period and group, a suppression rule for
 * small cohorts, the weighted curve over the mature rows, and the return KPIs.
 */
final class RetentionMatrixShaper {

	/** The offsets the KPIs report: day one, day seven and day thirty, when the horizon covers them. */
	private static final List<Integer> KPI_OFFSETS = List.of(1, 7, 30);

	/** The group state of the value split's ranked values; the value itself names the group. */
	private static final String VALUE_STATE = "value";

	/**
	 * Lists the acquisition periods that lie wholly inside the range. A week starts on Monday and a month on its first day;
	 * a period that begins before {@code firstDay} or ends after {@code lastDay} is left out, so a partial period is never
	 * reported.
	 *
	 * @param period  the period each cohort is grouped by
	 * @param firstDay the first UTC day a cohort may start on
	 * @param lastDay the last UTC day of the range
	 * @return the complete periods' start days, ascending; empty when none fits
	 */
	static List<LocalDate> periodStarts(RetentionPeriod period, LocalDate firstDay, LocalDate lastDay) {
		List<LocalDate> starts = new ArrayList<>();
		switch (period) {
			case DAY -> {
				for (LocalDate day = firstDay; !day.isAfter(lastDay); day = day.plusDays(1)) {
					starts.add(day);
				}
			}
			case WEEK -> {
				LocalDate start = firstDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
				if (start.isBefore(firstDay)) {
					start = start.plusWeeks(1);
				}
				for (; !start.plusDays(6).isAfter(lastDay); start = start.plusWeeks(1)) {
					starts.add(start);
				}
			}
			case MONTH -> {
				LocalDate start = firstDay.withDayOfMonth(1);
				if (start.isBefore(firstDay)) {
					start = start.plusMonths(1);
				}
				for (; !start.plusMonths(1).minusDays(1).isAfter(lastDay); start = start.plusMonths(1)) {
					starts.add(start);
				}
			}
		}
		return starts;
	}

	/**
	 * Shapes the matrix. Every period and group pair is reported; a pair below the minimum cohort, or with no members, is
	 * suppressed and carries no cells. The curve and the KPIs sum only reported rows, and the curve skips a row whose
	 * offset is still pending, so each offset is weighted over the rows that have settled there.
	 *
	 * @param spec         the validated request
	 * @param periodStarts the complete periods to report, ascending
	 * @param rows         the statement's rows, one per period, group and offset
	 * @param historyFrom  the first day with retained history, or null before the first build
	 * @param status       {@code ok}, {@code partial} or {@code building}
	 * @return the matrix
	 */
	static CohortMatrix shape(RetentionMatrixSpec spec, List<LocalDate> periodStarts, QueryResult<ClickHouseRow> rows,
		LocalDate historyFrom, String status) {
		int horizon = spec.horizonDays();
		Map<Slot, Tally> tallies = new HashMap<>();
		TreeSet<Group> groups = new TreeSet<>(Comparator.comparing(Group::state).thenComparing(Group::value));
		if (spec.split() == null) {
			groups.add(new Group("all", ""));
		}
		if (!rows.isEmpty()) {
			tally(rows, horizon, tallies, groups);
		}

		List<CohortMatrixRow> matrixRows = new ArrayList<>();
		List<Tally> reported = new ArrayList<>();
		long suppressedRows = 0;
		for (LocalDate period : periodStarts) {
			for (Group group : groups) {
				Tally tally = tallies.getOrDefault(new Slot(period, group), new Tally(horizon + 1));
				String label = VALUE_STATE.equals(group.state()) ? group.value() : group.state();
				if (tally.entrants < spec.minimumCohort()) {
					suppressedRows++;
					matrixRows.add(new CohortMatrixRow(period, label, null, true, List.of()));
					continue;
				}
				reported.add(tally);
				List<CohortMatrixCell> cells = new ArrayList<>();
				for (int offset = 0; offset <= horizon; offset++) {
					cells.add(cell(offset, tally, spec.minimumCohort()));
				}
				matrixRows.add(new CohortMatrixRow(period, label, tally.entrants, false, cells));
			}
		}
		return new CohortMatrix(status, spec.period().wireName(), spec.variant().wireName(), horizon,
			spec.minimumCohort(), spec.split(), historyFrom, matrixRows, suppressedRows, curve(reported, horizon),
			kpis(reported, horizon));
	}

	/**
	 * Adds each row's counts to the tally of its period and group, and collects the groups seen.
	 *
	 * @param rows    the statement's rows, one per period, group and offset
	 * @param horizon the last day offset
	 * @param tallies the tallies by period and group, filled in place
	 * @param groups  the groups seen, filled in place
	 */
	private static void tally(QueryResult<ClickHouseRow> rows, int horizon, Map<Slot, Tally> tallies,
		TreeSet<Group> groups) {
		int groupStateColumn = rows.column("group_state");
		int groupValueColumn = rows.column("group_value");
		int periodStartColumn = rows.column("period_start");
		int dayOffsetColumn = rows.column("day_offset");
		int entrantsColumn = rows.column("entrants");
		int returnedColumn = rows.column("returned_actors");
		int lostColumn = rows.column("lost_actors");
		int pendingColumn = rows.column("pending_actors");
		for (ClickHouseRow row : rows) {
			Group group = new Group(row.getString(groupStateColumn), row.getString(groupValueColumn));
			groups.add(group);
			Tally tally = tallies.computeIfAbsent(new Slot(LocalDate.parse(row.getString(periodStartColumn)), group),
				(key) -> new Tally(horizon + 1));
			int offset = (int) row.getLong(dayOffsetColumn);
			tally.entrants = row.getLong(entrantsColumn);
			tally.returned[offset] = row.getLong(returnedColumn);
			tally.lost[offset] = row.getLong(lostColumn);
			tally.pending[offset] = row.getLong(pendingColumn);
		}
	}

	/**
	 * @return one offset of one row: a fraction only when the offset has no pending actor and enough eligible actors
	 */
	private static CohortMatrixCell cell(int offset, Tally tally, int minimumCohort) {
		long returned = tally.returned[offset];
		long lost = tally.lost[offset];
		long pending = tally.pending[offset];
		long eligible = returned + lost;
		Double fraction = null;
		if (pending == 0 && eligible > 0 && eligible >= minimumCohort) {
			fraction = returned / (double) eligible;
		}
		return new CohortMatrixCell(offset, eligible, returned, lost, pending, fraction);
	}

	/**
	 * Sums every offset over the rows whose offset has settled, so each point is a weighted rate of the mature rows.
	 */
	private static List<CohortMatrixCell> curve(List<Tally> reported, int horizon) {
		List<CohortMatrixCell> curve = new ArrayList<>();
		for (int offset = 0; offset <= horizon; offset++) {
			long returned = 0;
			long lost = 0;
			for (Tally tally : reported) {
				if (tally.pending[offset] == 0) {
					returned += tally.returned[offset];
					lost += tally.lost[offset];
				}
			}
			long eligible = returned + lost;
			Double fraction = eligible > 0 ? returned / (double) eligible : null;
			curve.add(new CohortMatrixCell(offset, eligible, returned, lost, 0, fraction));
		}
		return curve;
	}

	/**
	 * Sums the reported rows at the KPI offsets the horizon covers. A KPI with any pending actor has no fraction.
	 */
	private static List<CohortMatrixCell> kpis(List<Tally> reported, int horizon) {
		List<CohortMatrixCell> kpis = new ArrayList<>();
		for (int offset : KPI_OFFSETS) {
			if (offset > horizon) {
				continue;
			}
			long returned = 0;
			long lost = 0;
			long pending = 0;
			for (Tally tally : reported) {
				returned += tally.returned[offset];
				lost += tally.lost[offset];
				pending += tally.pending[offset];
			}
			long eligible = returned + lost;
			Double fraction = null;
			if (pending == 0 && eligible > 0) {
				fraction = returned / (double) eligible;
			}
			kpis.add(new CohortMatrixCell(offset, eligible, returned, lost, pending, fraction));
		}
		return kpis;
	}

	/**
	 * One period and group, with its counts per offset.
	 */
	private static final class Tally {

		/** Actors in the cohort. */
		private long entrants;

		/** Actors that returned at each offset. */
		private final long[] returned;

		/** Settled actors that did not return at each offset. */
		private final long[] lost;

		/** Actors whose window at each offset is still open. */
		private final long[] pending;

		private Tally(int offsetCount) {
			this.returned = new long[offsetCount];
			this.lost = new long[offsetCount];
			this.pending = new long[offsetCount];
		}
	}

	/**
	 * A period and group key.
	 *
	 * @param period the period start
	 * @param group  the group key
	 */
	private record Slot(LocalDate period, Group group) {
	}

	/**
	 * A split group: its state and, for a value group, the value.
	 *
	 * @param state the group state
	 * @param value the value, empty for every other state
	 */
	private record Group(String state, String value) {
	}
}
