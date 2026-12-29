package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorSql;
import cc.fascinated.prism.analytics.query.compiler.actor.daily.ActorDailyCounts;
import cc.fascinated.prism.analytics.query.compiler.actor.daily.ActorDailySql;
import cc.fascinated.prism.analytics.query.service.execution.ClickHouseRow;
import cc.fascinated.prism.analytics.query.service.execution.QueryResult;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

/**
 * Adds the active days of actors up to the counts of each reported day.
 */
final class ActorDailyShaper {

	private final LocalDate firstDay;
	private final int longestWindow;
	private final long[] daily;
	private final long[] weekly;
	private final long[] monthly;
	private final long[] first;
	private final long[] entries;
	private final long[] firstEntries;

	/**
	 * @param scan          the reported days
	 * @param longestWindow the longest rolling window the gaps between active days are told apart for
	 */
	ActorDailyShaper(ActorScan scan, int longestWindow) {
		this.firstDay = scan.firstDay();
		this.longestWindow = longestWindow;
		int dayCount = (int) (scan.lastDay().toEpochDay() - firstDay.toEpochDay() + 1);
		this.daily = new long[dayCount];
		this.weekly = new long[dayCount];
		this.monthly = new long[dayCount];
		this.first = new long[dayCount];
		this.entries = new long[dayCount];
		this.firstEntries = new long[dayCount];
	}

	/**
	 * @param scan          the days the statements read and report
	 * @param longestWindow the longest rolling window the gaps between active days were told apart for
	 * @param activeDays    the rows of {@code active_days}, or {@code null} when it was not run
	 * @param entries       the rows of {@code entries}, or {@code null} when it was not run
	 * @return the counts
	 */
	static ActorDailyCounts counts(ActorScan scan, int longestWindow, QueryResult<ClickHouseRow> activeDays,
		QueryResult<ClickHouseRow> entries) {
		ActorDailyShaper shaper = new ActorDailyShaper(scan, longestWindow);
		if (activeDays != null) {
			for (ClickHouseRow row : activeDays) {
				long item = row.getLong("item");
				int gap = (int) (item % ActorDailySql.DAY_STRIDE);
				shaper.addActors(item / ActorDailySql.DAY_STRIDE, gap == ActorDailySql.FIRST_DAY ? 0 : gap, row.getLong("actors"));
			}
		}
		if (entries != null) {
			entries.forEach((row) -> shaper.addEntries(row.getLong("day"), row.getLong("entries"), row.getLong("new_entries")));
		}
		return shaper.counts();
	}

	/**
	 * Adds actors that were active on a day.
	 *
	 * @param day    the day since 1970
	 * @param gap    how many days later they were active again; 0 says instead that it was their first day, which is told in
	 *               addition
	 * @param actors how many there are
	 */
	void addActors(long day, int gap, long actors) {
		int index = (int) (day - firstDay.toEpochDay());
		if (gap == 0) {
			add(first, index, 1, actors);
			return;
		}
		add(daily, index, 1, actors);
		add(weekly, index, Math.min(gap, ActorSql.WEEK_DAYS), actors);
		add(monthly, index, Math.min(gap, ActorSql.MONTH_DAYS), actors);
	}

	/**
	 * @param day          the day since 1970
	 * @param added        how many entry events were sent on it
	 * @param firstOfActor how many of the actors that sent one never did before
	 */
	void addEntries(long day, long added, long firstOfActor) {
		int index = (int) (day - firstDay.toEpochDay());
		add(entries, index, 1, added);
		add(firstEntries, index, 1, firstOfActor);
	}

	/**
	 * @return the counts; a rolling window longer than the longest one is {@code null}
	 */
	ActorDailyCounts counts() {
		long[] returning = new long[daily.length];
		for (int index = 0; index < returning.length; index++) {
			returning[index] = daily[index] - first[index];
		}
		return new ActorDailyCounts(byDay(daily), longestWindow < ActorSql.WEEK_DAYS ? null : byDay(weekly),
			longestWindow < ActorSql.MONTH_DAYS ? null : byDay(monthly), byDay(first), byDay(returning), byDay(entries),
			byDay(firstEntries));
	}

	private static void add(long[] counts, int day, int length, long added) {
		for (int index = Math.max(0, day); index < Math.min(counts.length, day + length); index++) {
			counts[index] += added;
		}
	}

	private Map<LocalDate, Long> byDay(long[] counts) {
		Map<LocalDate, Long> byDay = HashMap.newHashMap(counts.length);
		for (int index = 0; index < counts.length; index++) {
			byDay.put(firstDay.plusDays(index), counts[index]);
		}
		return byDay;
	}
}
