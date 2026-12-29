package cc.fascinated.prism.analytics.actor.document;

import cc.fascinated.prism.common.time.UtcDays;

/**
 * Collects what the events of one actor say about one day at one place.
 */
final class SeenDay {
	private int first = -1;
	private int hours;
	private int streams;
	private boolean active;
	private int entries;

	/**
	 * Takes in one event.
	 *
	 * @param instant    its milliseconds into the day
	 * @param seenOn     the bits of the streams it proves the actor was seen on, 0 when it does not
	 * @param isActivity whether it is an activity event
	 * @param isEntry    whether it is an entry event
	 */
	void add(int instant, int seenOn, boolean isActivity, boolean isEntry) {
		if (seenOn != 0) {
			first = first < 0 ? instant : Math.min(first, instant);
			hours |= hourOf(instant);
			streams |= seenOn;
		}
		active |= isActivity;
		if (isEntry) {
			entries++;
		}
	}

	static int hourOf(int instant) {
		return 1 << instant / (int) UtcDays.HOUR_MILLIS;
	}

	int first() {
		return first;
	}

	int hours() {
		return hours;
	}

	int streams() {
		return streams;
	}

	boolean active() {
		return active;
	}

	int entries() {
		return entries;
	}

	boolean isKnown(int knownFirst, int knownHours, int knownStreams, boolean knownActive) {
		return isKnown(first, hours, streams, active, entries, knownFirst, knownHours, knownStreams, knownActive);
	}

	static boolean isKnown(int first, int hours, int streams, boolean active, int entries, int knownFirst, int knownHours,
		int knownStreams, boolean knownActive) {
		return entries == 0 && (first < 0 || knownFirst >= 0 && knownFirst <= first) && (hours & ~knownHours) == 0
			&& (streams & ~knownStreams) == 0 && (!active || knownActive);
	}
}
