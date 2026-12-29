package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionSql;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.ActorCohortCount;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.ActorCohortSql;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Adds the items of the cohort statement up to the dense grid of cohort days, horizons and acquisition groups.
 */
final class ActorCohortShaper {

	private static final Comparator<Group> BY_NAME = Comparator.comparing(Group::state).thenComparing(Group::value);
	/** Every actor whose group is known. */
	static final Group ALL = new Group(ActorSql.ALL_GROUP, "");

	/**
	 * Builds the grid.
	 * <p>
	 * With an acquisition dimension each entrant counts in its own group and in {@code all}, except an {@code incomplete} one,
	 * which is only reported as such. The values with the most entrants keep their name, ties by name, and the rest become
	 * {@code other}. Churn is about everyone active on a day, so only {@code all} has it.
	 *
	 * @param plan the cohort plan
	 * @param scan the day bounds the statement read
	 * @param rows the statement's rows
	 * @return the cells by day, horizon and group; without an acquisition dimension the group {@code all} is always there,
	 *     with one only groups that somebody entered are
	 */
	static List<ActorCohortCount> cells(ActorPlan plan, ActorScan scan, QueryResult<ClickHouseRow> rows) {
		int dayCount = scan.dayCount();
		int codeCount = codeCount(plan);
		boolean grouped = plan.acquisitionDimension() != null;
		Map<Group, long[]> countsByGroup = new HashMap<>();
		if (!rows.isEmpty()) {
			long firstItem = scan.firstDay().toEpochDay() * ActorCohortSql.DAY_STRIDE;
			int stateColumn = rows.findColumn("state");
			int valueColumn = rows.findColumn("value");
			int itemColumn = rows.column("item");
			int actorsColumn = rows.column("actors");
			for (ClickHouseRow row : rows) {
				Group group = grouped ? new Group(row.getString(stateColumn), row.getString(valueColumn)) : ALL;
				int item = (int) (row.getLong(itemColumn) - firstItem);
				countsByGroup.computeIfAbsent(group, (key) -> new long[dayCount * codeCount])[
					item / ActorCohortSql.DAY_STRIDE * codeCount + item % ActorCohortSql.DAY_STRIDE] += row.getLong(actorsColumn);
			}
		}
		return grid(plan, scan, countsByGroup);
	}

	/**
	 * @param plan   the cohort plan
	 * @param scan   the reported days
	 * @param counts what is known of the actors of each group, of the group {@link #ALL} alone when the plan has none
	 * @return the same grid
	 */
	static List<ActorCohortCount> cells(ActorPlan plan, ActorScan scan, Map<Group, Counts> counts) {
		Map<Group, long[]> countsByGroup = HashMap.newHashMap(counts.size());
		counts.forEach((group, counted) -> countsByGroup.put(group, counted.counts));
		return grid(plan, scan, countsByGroup);
	}

	/**
	 * @return how many counts a day has: its entrants, those that returned after each horizon, and everyone active by how
	 *     many horizons passed until they were active again
	 */
	private static int codeCount(ActorPlan plan) {
		return 2 * plan.horizonDays().size() + 2;
	}

	private static List<ActorCohortCount> grid(ActorPlan plan, ActorScan scan, Map<Group, long[]> countsByGroup) {
		int dayCount = scan.dayCount();
		int codeCount = codeCount(plan);
		Map<Group, long[]> reported = new TreeMap<>(BY_NAME);
		if (plan.acquisitionDimension() != null) {
			group(countsByGroup, dayCount, codeCount, reported);
		} else {
			reported.put(ALL, countsByGroup.getOrDefault(ALL, new long[dayCount * codeCount]));
		}
		return reportedCells(plan, scan, reported);
	}

	/**
	 * Collects the counts of the actors of a group: for every day the entrants, for each horizon those that returned after
	 * it, and everyone active by how many horizons passed until they were active again.
	 */
	static final class Counts {

		private final long firstDay;
		private final List<Integer> horizonDays;
		private final int codeCount;
		private final long[] counts;

		Counts(ActorPlan plan, ActorScan scan) {
			this.firstDay = scan.firstDay().toEpochDay();
			this.horizonDays = plan.horizonDays();
			this.codeCount = codeCount(plan);
			this.counts = new long[scan.dayCount() * codeCount];
		}

		/**
		 * @param day    the day since 1970
		 * @param actors how many were active for the first time on it
		 */
		void addEntrants(long day, long actors) {
			counts[position(day)] += actors;
		}

		/**
		 * @param day    the first active day of the actors
		 * @param after  how many days later they were active too
		 * @param actors how many there are
		 */
		void addReturned(long day, int after, long actors) {
			int horizon = Collections.binarySearch(horizonDays, after);
			if (horizon >= 0) {
				counts[position(day) + 1 + horizon] += actors;
			}
		}

		/**
		 * @param day    a day the actors were active on
		 * @param gap    how many days later they were active again
		 * @param actors how many there are
		 */
		void addGap(long day, long gap, long actors) {
			int passed = 0;
			while (passed < horizonDays.size() && gap > horizonDays.get(passed)) {
				passed++;
			}
			counts[position(day) + horizonDays.size() + 1 + passed] += actors;
		}

		private int position(long day) {
			return (int) (day - firstDay) * codeCount;
		}
	}

	private static List<ActorCohortCount> reportedCells(ActorPlan plan, ActorScan scan, Map<Group, long[]> reported) {
		int dayCount = scan.dayCount();
		int horizonCount = plan.horizonDays().size();
		List<ActorCohortCount> cells = new ArrayList<>(dayCount * horizonCount * reported.size());
		for (int day = 0; day < dayCount; day++) {
			for (int horizon = 0; horizon < horizonCount; horizon++) {
				for (Map.Entry<Group, long[]> entry : reported.entrySet()) {
					cells.add(cell(plan, scan, day, horizon, entry.getKey(), entry.getValue()));
				}
			}
		}
		return cells;
	}

	private static ActorCohortCount cell(ActorPlan plan, ActorScan scan, int day, int horizon, Group group, long[] counts) {
		int horizonCount = plan.horizonDays().size();
		int start = day * codeCount(plan);
		long baseline = 0;
		long churned = 0;
		if (ALL.equals(group)) {
			for (int passed = 0; passed <= horizonCount; passed++) {
				long actors = counts[start + horizonCount + 1 + passed];
				baseline += actors;
				churned += passed > horizon ? actors : 0;
			}
		}
		return new ActorCohortCount(scan.firstDay().plusDays(day), plan.horizonDays().get(horizon), group.state(), group.value(),
			counts[start], counts[start + 1 + horizon], baseline, churned);
	}

	/**
	 * Folds the raw values into the reported groups. A group nobody entered is left out.
	 */
	private static void group(Map<Group, long[]> countsByGroup, int dayCount, int codeCount, Map<Group, long[]> reported) {
		long[] all = new long[dayCount * codeCount];
		Map<Group, Long> entrantsByValue = new HashMap<>();
		countsByGroup.forEach((group, counts) -> {
			if (ActorCohortSql.VALUE.equals(group.state())) {
				entrantsByValue.put(group, entrants(counts, codeCount));
			}
			for (int index = 0; index < counts.length; index++) {
				boolean churn = index % codeCount > codeCount / 2 - 1;
				all[index] += churn || !ActorCohortSql.INCOMPLETE.equals(group.state()) ? counts[index] : 0;
			}
		});
		List<Group> top = entrantsByValue.entrySet().stream()
			.sorted(Map.Entry.<Group, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey(BY_NAME)))
			.limit(ActorAcquisitionSql.MAX_VALUE_GROUPS).map(Map.Entry::getKey).toList();
		countsByGroup.forEach((group, counts) -> {
			boolean folded = ActorCohortSql.VALUE.equals(group.state()) && !top.contains(group);
			reported.merge(folded ? new Group("other", "") : group, counts, ActorCohortShaper::sum);
		});
		reported.put(ALL, all);
		reported.values().removeIf((counts) -> entrants(counts, codeCount) == 0);
	}

	private static long entrants(long[] counts, int codeCount) {
		long entrants = 0;
		for (int index = 0; index < counts.length; index += codeCount) {
			entrants += counts[index];
		}
		return entrants;
	}

	private static long[] sum(long[] left, long[] right) {
		long[] sum = Arrays.copyOf(left, left.length);
		for (int index = 0; index < sum.length; index++) {
			sum[index] += right[index];
		}
		return sum;
	}

	/**
	 * @param state what is known of where the actors came from
	 * @param value the value, empty unless there is one
	 */
	record Group(String state, String value) {
	}
}
