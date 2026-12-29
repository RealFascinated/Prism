package cc.fascinated.prism.analytics.actor.document;

import java.util.Arrays;
import java.util.function.IntPredicate;

/**
 * The UTC days an actor was seen on at one place, ascending. The elements of the arrays belong together.
 *
 * @param days    the days since 1970
 * @param firsts  the first qualifying event of the day in milliseconds since its start, -1 on a day without one
 * @param hours   one bit per UTC hour with a qualifying event, 0 on a day without one
 * @param streams the streams with a join or heartbeat, one bit each
 * @param active  whether an activity event was seen
 * @param entries how many entry events were seen
 */
public record PlaceDays(int[] days, int[] firsts, int[] hours, int[] streams, boolean[] active, int[] entries) {
	private static final long DAY_BYTES = 21;

	public static final PlaceDays NONE = new PlaceDays(new int[0], new int[0], new int[0], new int[0], new boolean[0], new int[0]);

	public int size() {
		return days.length;
	}

	long bytes() {
		return DAY_BYTES * size();
	}

	/**
	 * @param chosen the streams that count, one bit each
	 * @return the days the actor was seen on one of them
	 */
	public int[] seenOn(int chosen) {
		return daysWhere((index) -> (streams[index] & chosen) != 0);
	}

	/**
	 * @return the days with an activity event
	 */
	public int[] activityDays() {
		return daysWhere((index) -> active[index]);
	}

	/**
	 * Puts together what was seen of one actor at two places that count as one.
	 *
	 * @param other       the days at the other place
	 * @param withEntries whether its entries are further ones, not the same ones seen from the other side
	 * @return the days it was seen on at either place
	 */
	public PlaceDays plus(PlaceDays other, boolean withEntries) {
		if (size() == 0 && withEntries) {
			return other;
		}
		int[] merged = new int[size() + other.size()];
		int count = 0;
		int left = 0;
		int right = 0;
		while (left < size() || right < other.size()) {
			int day = Math.min(left < size() ? days[left] : Integer.MAX_VALUE,
				right < other.size() ? other.days[right] : Integer.MAX_VALUE);
			left += left < size() && days[left] == day ? 1 : 0;
			right += right < other.size() && other.days[right] == day ? 1 : 0;
			merged[count++] = day;
		}
		PlaceDays union = ofSize(count);
		System.arraycopy(merged, 0, union.days, 0, count);
		Arrays.fill(union.firsts, -1);
		addTo(union, true);
		other.addTo(union, withEntries);
		return union;
	}

	private void addTo(PlaceDays union, boolean withEntries) {
		int target = 0;
		for (int index = 0; index < size(); index++) {
			while (union.days[target] != days[index]) {
				target++;
			}
			if (firsts[index] >= 0 && (union.firsts[target] < 0 || firsts[index] < union.firsts[target])) {
				union.firsts[target] = firsts[index];
			}
			union.hours[target] |= hours[index];
			union.streams[target] |= streams[index];
			union.active[target] |= active[index];
			union.entries[target] += withEntries ? entries[index] : 0;
		}
	}

	static PlaceDays ofSize(int size) {
		return new PlaceDays(new int[size], new int[size], new int[size], new int[size], new boolean[size], new int[size]);
	}

	boolean hasSameValues(PlaceDays other) {
		return this == other || Arrays.equals(days, other.days) && Arrays.equals(firsts, other.firsts)
			&& Arrays.equals(hours, other.hours) && Arrays.equals(streams, other.streams)
			&& Arrays.equals(active, other.active) && Arrays.equals(entries, other.entries);
	}

	private int[] daysWhere(IntPredicate condition) {
		int[] found = new int[days.length];
		int count = 0;
		for (int index = 0; index < days.length; index++) {
			if (condition.test(index)) {
				found[count++] = days[index];
			}
		}
		return Arrays.copyOf(found, count);
	}

	/**
	 * Takes in what was seen on one day in addition to what is known of it.
	 *
	 * @param day  the day since 1970
	 * @param seen what was seen
	 * @return the days with the addition, or this when it says nothing new
	 */
	PlaceDays with(int day, SeenDay seen) {
		int found = Arrays.binarySearch(days, day);
		if (found >= 0 && seen.isKnown(firsts[found], hours[found], streams[found], active[found])) {
			return this;
		}
		int index = found >= 0 ? found : -found - 1;
		PlaceDays next = found >= 0
			? new PlaceDays(days, firsts.clone(), hours.clone(), streams.clone(), active.clone(), entries.clone())
			: opened(index, day);
		next.firsts[index] = next.firsts[index] < 0 ? seen.first()
			: seen.first() < 0 ? next.firsts[index] : Math.min(next.firsts[index], seen.first());
		next.hours[index] |= seen.hours();
		next.streams[index] |= seen.streams();
		next.active[index] |= seen.active();
		next.entries[index] += seen.entries();
		return next;
	}

	private PlaceDays opened(int index, int day) {
		PlaceDays next = new PlaceDays(opened(days, index), opened(firsts, index), opened(hours, index),
			opened(streams, index), new boolean[size() + 1], opened(entries, index));
		System.arraycopy(active, 0, next.active, 0, index);
		System.arraycopy(active, index, next.active, index + 1, size() - index);
		next.days[index] = day;
		next.firsts[index] = -1;
		return next;
	}

	private static int[] opened(int[] values, int index) {
		int[] wider = new int[values.length + 1];
		System.arraycopy(values, 0, wider, 0, index);
		System.arraycopy(values, index, wider, index + 1, values.length - index);
		return wider;
	}

	/**
	 * @param floorDay the oldest day to keep
	 * @return the days from then on
	 */
	PlaceDays from(int floorDay) {
		if (size() == 0 || days[0] >= floorDay) {
			return this;
		}
		int found = Arrays.binarySearch(days, floorDay);
		int start = found >= 0 ? found : -found - 1;
		int end = size();
		return new PlaceDays(Arrays.copyOfRange(days, start, end), Arrays.copyOfRange(firsts, start, end),
			Arrays.copyOfRange(hours, start, end), Arrays.copyOfRange(streams, start, end),
			Arrays.copyOfRange(active, start, end), Arrays.copyOfRange(entries, start, end));
	}

	/**
	 * Tells whether an event says nothing new about its day.
	 *
	 * @param day     the day since 1970
	 * @param first   the milliseconds into the day when the event qualifies, else -1
	 * @param hour    the bit of its hour when it qualifies, else 0
	 * @param stream  the bits of the streams it was seen on
	 * @param isActivity whether it is an activity event
	 * @return whether everything it says is known
	 */
	boolean knows(int day, int first, int hour, int stream, boolean isActivity) {
		int found = Arrays.binarySearch(days, day);
		return found >= 0 && SeenDay.isKnown(first, hour, stream, isActivity, 0, firsts[found], hours[found], streams[found],
			active[found]);
	}
}
