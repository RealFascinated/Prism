package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.RetentionCount;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.RetentionMatrixSpec;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.RetentionMatrixSql;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.RetentionPeriod;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.RetentionVariant;
import cc.fascinated.prism.analytics.query.dto.retention.CohortMatrix;
import cc.fascinated.prism.analytics.query.dto.retention.CohortMatrixCell;
import cc.fascinated.prism.analytics.query.dto.retention.CohortMatrixRow;
import cc.fascinated.prism.common.time.UtcDays;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Turns the matrix rows of ClickHouse into the response: one row per acquisition period and group, a suppression rule for
 * small cohorts, the weighted curve over the mature rows, and the return KPIs.
 */
final class RetentionMatrixShaper {

	/** The offsets the KPIs report: day one, day seven and day thirty, when the horizon covers them. */
	private static final List<Integer> KPI_OFFSETS = List.of(1, 7, 30);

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
		LocalDate start = period.startOf(firstDay);
		if (start.isBefore(firstDay)) {
			start = period.next(start);
		}
		for (LocalDate next = period.next(start); !next.minusDays(1).isAfter(lastDay); next = period.next(start)) {
			starts.add(start);
			start = next;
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
	 * @param rows         the statement's rows, one per split value and item
	 * @param settledUntil the instant every event has arrived for, in epoch milliseconds
	 * @param historyFrom  the first day with retained history, or null before the first build
	 * @param status       {@code ok}, {@code partial} or {@code building}
	 * @return the matrix
	 */
	static CohortMatrix shape(RetentionMatrixSpec spec, List<LocalDate> periodStarts, List<RetentionCount> stored,
		long settledUntil, LocalDate historyFrom, String status) {
		int horizon = spec.horizonDays();
		Map<Slot, Tally> tallies = new HashMap<>();
		TreeSet<Group> groups = new TreeSet<>(Comparator.comparing(Group::state).thenComparing(Group::value));
		if (spec.split() == null) {
			groups.add(new Group("all", ""));
		}
		tally(spec, stored, settledUntil, tallies, groups);

		List<CohortMatrixRow> matrixRows = new ArrayList<>();
		List<Tally> reported = new ArrayList<>();
		long suppressedRows = 0;
		for (LocalDate period : periodStarts) {
			for (Group group : groups) {
				Tally tally = tallies.getOrDefault(new Slot(period, group), new Tally(horizon + 1));
				String label = RetentionMatrixSql.VALUE.equals(group.state()) ? group.value() : group.state();
				if (tally.entrants < spec.minimumCohort()) {
					suppressedRows++;
					matrixRows.add(new CohortMatrixRow(period, label, null, true, List.of()));
					continue;
				}
				reported.add(tally);
				List<CohortMatrixCell> cells = new ArrayList<>();
				for (int offset = 0; offset <= horizon; offset++) {
					cells.add(cell(offset, tally.returned[offset], tally.lost[offset], tally.pending[offset],
						spec.minimumCohort()));
				}
				matrixRows.add(new CohortMatrixRow(period, label, tally.entrants, false, cells));
			}
		}
		return new CohortMatrix(status, spec.period().wireName(), spec.variant().wireName(), horizon,
			spec.minimumCohort(), spec.split(), historyFrom, matrixRows, suppressedRows, curve(reported, horizon),
			kpis(reported, horizon));
	}

	/**
	 * Adds the actors up per period and group, and collects the groups seen. An offset is settled once the day it falls on is,
	 * and with the rolling variant once the horizon is, since a later return still counts for every offset before it.
	 */
	private static void tally(RetentionMatrixSpec spec, List<RetentionCount> stored, long settledUntil,
		Map<Slot, Tally> tallies, TreeSet<Group> groups) {
		int horizon = spec.horizonDays();
		Set<String> top = topValues(spec, stored);
		Map<Group, Map<Long, long[]>> countsByGroup = new HashMap<>();
		for (RetentionCount count : stored) {
			Group group = new Group("all", "");
			if (spec.split() != null) {
				boolean folded = RetentionMatrixSql.VALUE.equals(count.state()) && !top.contains(count.value());
				group = folded ? new Group("other", "") : new Group(count.state(), count.value());
			}
			long[] counts = countsByGroup.computeIfAbsent(group, (key) -> new HashMap<>())
				.computeIfAbsent(count.item() / RetentionMatrixSql.DAY_STRIDE, (day) -> new long[horizon + 2]);
			counts[(int) (count.item() % RetentionMatrixSql.DAY_STRIDE)] += count.actors();
		}
		countsByGroup.forEach((group, countsByDay) -> {
			groups.add(group);
			countsByDay.forEach((firstDay, counts) -> {
				Tally tally = tallies.computeIfAbsent(new Slot(spec.period().startOf(LocalDate.ofEpochDay(firstDay)), group),
					(slot) -> new Tally(horizon + 1));
				long entrants = spec.variant() == RetentionVariant.EXACT ? counts[0] : Arrays.stream(counts).sum();
				tally.entrants += entrants;
				long left = spec.variant() == RetentionVariant.SURVIVAL ? entrants - counts[0] : entrants;
				for (int offset = 0; offset <= horizon; offset++) {
					long returned = spec.variant() == RetentionVariant.EXACT ? counts[offset] : left;
					left -= counts[spec.variant() == RetentionVariant.SURVIVAL ? offset + 1 : offset];
					int settlesOn = spec.variant() == RetentionVariant.ROLLING ? horizon : offset;
					boolean settled = (firstDay + settlesOn + 1) * UtcDays.DAY_MILLIS <= settledUntil;
					tally.returned[offset] += returned;
					(settled ? tally.lost : tally.pending)[offset] += entrants - returned;
				}
			});
		});
	}

	/**
	 * Ranks the split's values by their cohort members, ties by name, and keeps the largest that reach the minimum cohort.
	 */
	private static Set<String> topValues(RetentionMatrixSpec spec, List<RetentionCount> stored) {
		Map<String, Long> members = new HashMap<>();
		for (RetentionCount count : stored) {
			boolean member = spec.variant() != RetentionVariant.EXACT || count.item() % RetentionMatrixSql.DAY_STRIDE == 0;
			if (member && RetentionMatrixSql.VALUE.equals(count.state())) {
				members.merge(count.value(), count.actors(), Long::sum);
			}
		}
		return members.entrySet().stream().filter((entry) -> entry.getValue() >= spec.minimumCohort())
			.sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
			.limit(ActorAcquisitionSql.MAX_VALUE_GROUPS).map(Map.Entry::getKey).collect(Collectors.toSet());
	}

	/**
	 * @return one offset: a fraction only when it has no pending actor and enough eligible actors
	 */
	private static CohortMatrixCell cell(int offset, long returned, long lost, long pending, int minimumCohort) {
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
			curve.add(cell(offset, returned, lost, 0, 1));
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
			kpis.add(cell(offset, returned, lost, pending, 1));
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
