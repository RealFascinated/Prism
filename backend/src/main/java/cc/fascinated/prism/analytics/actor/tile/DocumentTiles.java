package cc.fascinated.prism.analytics.actor.tile;

import cc.fascinated.prism.analytics.actor.document.ActorDocument;
import cc.fascinated.prism.analytics.actor.document.ActorPlaceDocument;
import cc.fascinated.prism.analytics.actor.document.PlaceDays;
import cc.fascinated.prism.analytics.actor.document.PlaceKey;
import cc.fascinated.prism.analytics.actor.document.PlaceSessions;
import cc.fascinated.prism.analytics.actor.document.TrackedSession;
import cc.fascinated.prism.analytics.actor.engine.KindPlan;
import cc.fascinated.prism.analytics.actor.engine.RoutedNames;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.tile.TileChanges.Series;
import cc.fascinated.prism.analytics.actor.tile.TileChanges.SeriesKey;
import cc.fascinated.prism.common.time.UtcDays;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;

/**
 * Works out what the documents of actors count in the tiles. What a document counts depends on nothing but the document
 * and the oldest day that is kept, so taking away what the old one counted leaves nothing of it behind.
 */
public final class DocumentTiles {

	/** The lengths in connected milliseconds at which a class of {@link TileFamily#FIRST_SESSIONS} begins. */
	public static final List<Long> FIRST_SESSION_EDGES =
		List.of(0L, 60_000L, 300_000L, 600_000L, 900_000L, 1_800_000L, 3_600_000L);

	private final TileChanges changes;
	private final List<String> streams;
	private final List<String> activityStreams;
	private final List<String> dimensions;
	private final RoutedNames routedNames;
	private final int floorBefore;
	private final int floorDay;

	/**
	 * @param changes     takes what changes
	 * @param plan        what the kind's events mean
	 * @param routedNames the names whose actors count for a partition
	 * @param floorBefore the oldest day that was kept when the old documents were counted
	 * @param floorDay    the oldest day that is kept from now on; nothing but first days is written about days before it
	 */
	public DocumentTiles(TileChanges changes, KindPlan plan, RoutedNames routedNames, int floorBefore, int floorDay) {
		this.changes = changes;
		this.streams = plan.streams().stream().map(ActorRules.Stream::id).toList();
		this.activityStreams = plan.activityStreams();
		this.dimensions = plan.rules().acquisition() == null ? List.of()
			: plan.rules().acquisition().stream().map(ActorRules.Acquisition::key).toList();
		this.routedNames = routedNames;
		this.floorBefore = floorBefore;
		this.floorDay = floorDay;
	}

	/**
	 * Replaces what an actor counts.
	 *
	 * @param before what was known of the actor
	 * @param after  what is known from now on
	 */
	public void replace(ActorDocument before, ActorDocument after) {
		if (before == after && floorBefore == floorDay) {
			return;
		}
		List<Split> splitsBefore = splitsOf(before, floorBefore);
		List<Split> splitsAfter = splitsOf(after, floorDay);
		boolean isSplitAnew = !splitsBefore.equals(splitsAfter);
		Set<PlaceKey> places = new HashSet<>();
		before.places().forEach((place) -> places.add(place.key()));
		after.places().forEach((place) -> places.add(place.key()));
		Set<String> partitions = new HashSet<>();
		for (PlaceKey key : places) {
			ActorPlaceDocument placeBefore = before.place(key);
			ActorPlaceDocument placeAfter = after.place(key);
			if (placeBefore == placeAfter && !isSplitAnew) {
				continue;
			}
			switch (key.scope()) {
				case PlaceKey.ACTOR -> {
					PlaceDays daysBefore = daysOf(placeBefore);
					PlaceDays daysAfter = daysOf(placeAfter);
					replaceSessions(key, sessionsOf(placeBefore), sessionsOf(placeAfter));
					replaceDays(key, splitsBefore, splitsAfter, daysBefore, daysAfter);
					replaceFirst(key, splitsBefore, splitsAfter, firstSeen(daysBefore), firstSeen(daysAfter));
				}
				case PlaceKey.PARTITION -> {
					replaceSessions(key, sessionsOf(placeBefore), sessionsOf(placeAfter));
					replaceFirst(key, splitsBefore, splitsAfter, firstConnected(sessionsOf(placeBefore)),
						firstConnected(sessionsOf(placeAfter)));
					partitions.add(key.partitionKey());
				}
				default -> {
					String partition = routedNames.partitions().get(key.partitionKey());
					if (partition != null) {
						partitions.add(partition);
					}
				}
			}
		}
		for (String partition : partitions) {
			PlaceKey key = new PlaceKey(PlaceKey.PARTITION, partition, "");
			replaceDays(key, splitsBefore, splitsAfter, daysAt(key, before), daysAt(key, after));
		}
	}

	private List<Split> splitsOf(ActorDocument actor, int oldestDay) {
		List<Split> splits = new ArrayList<>(dimensions.size());
		for (String dimension : dimensions) {
			splits.add(Split.of(dimension, actor, oldestDay));
		}
		return splits;
	}

	private static PlaceDays daysOf(ActorPlaceDocument place) {
		return place == null ? PlaceDays.NONE : place.days();
	}

	private static PlaceSessions sessionsOf(ActorPlaceDocument place) {
		return place == null ? PlaceSessions.NONE : place.sessions();
	}

	/**
	 * @return the days an actor was at a partition, by its own events or because a proxy sent the actor there
	 */
	private PlaceDays daysAt(PlaceKey partition, ActorDocument actor) {
		PlaceDays days = daysOf(actor.place(partition));
		if (routedNames.partitions().isEmpty()) {
			return days;
		}
		for (ActorPlaceDocument place : actor.places()) {
			if (place.key().scope() == PlaceKey.NAME
				&& partition.partitionKey().equals(routedNames.partitions().get(place.key().partitionKey()))) {
				days = days.plus(place.days(), !place.key().ownPartition().equals(partition.partitionKey()));
			}
		}
		return days;
	}

	private static long firstSeen(PlaceDays days) {
		for (int index = 0; index < days.size(); index++) {
			if (days.firsts()[index] >= 0) {
				return days.days()[index] * UtcDays.DAY_MILLIS + days.firsts()[index];
			}
		}
		return Long.MAX_VALUE;
	}

	private static long firstConnected(PlaceSessions sessions) {
		long first = Long.MAX_VALUE;
		for (int session = 0; session < sessions.size() && sessions.starts()[session] < first; session++) {
			for (int range = sessions.firstConnected(session); range < sessions.connectedEnds()[session]; range++) {
				if (sessions.connected()[2 * range] < sessions.connected()[2 * range + 1]) {
					first = Math.min(first, sessions.connected()[2 * range]);
					break;
				}
			}
		}
		return first;
	}

	private void replaceFirst(PlaceKey place, List<Split> splitsBefore, List<Split> splitsAfter, long before, long after) {
		if (before != after) {
			addFirst(place, Split.NONE, before, -1);
			addFirst(place, Split.NONE, after, 1);
			addFirstAt(place, before, -1);
			addFirstAt(place, after, 1);
		}
		for (int dimension = 0; dimension < dimensions.size(); dimension++) {
			if (before != after || !splitsBefore.get(dimension).equals(splitsAfter.get(dimension))) {
				addFirst(place, splitsBefore.get(dimension), before, -1);
				addFirst(place, splitsAfter.get(dimension), after, 1);
			}
		}
	}

	private void addFirst(PlaceKey place, Split split, long at, int sign) {
		if (at != Long.MAX_VALUE) {
			long day = at / UtcDays.DAY_MILLIS;
			series(TileFamily.FIRST, place, TileFamily.EVERYTHING, split).add(TileFamily.FIRST.firstSlotOf(day), day, sign);
		}
	}

	private void addFirstAt(PlaceKey place, long at, int sign) {
		if (at != Long.MAX_VALUE) {
			series(TileFamily.FIRST_AT, place, TileFamily.EVERYTHING)
				.add((int) (at / UtcDays.DAY_MILLIS), at % UtcDays.DAY_MILLIS, sign);
		}
	}

	private Series series(TileFamily family, PlaceKey place, int selection) {
		return series(family, place, selection, Split.NONE);
	}

	private Series series(TileFamily family, PlaceKey place, int selection, Split split) {
		return changes.of(new SeriesKey(family, place.scope(), place.partitionKey(), selection, split));
	}

	private void replaceDays(PlaceKey place, List<Split> splitsBefore, List<Split> splitsAfter, PlaceDays before,
		PlaceDays after) {
		boolean isSplitAnew = !splitsBefore.equals(splitsAfter);
		if (before == after && !isSplitAnew) {
			return;
		}
		int[] seenBefore = before.seenOn(-1);
		int[] seenAfter = after.seenOn(-1);
		int[] activeBefore = before.activityDays();
		int[] activeAfter = after.activityDays();
		for (int dimension = 0; dimension < dimensions.size(); dimension++) {
			Split splitBefore = splitsBefore.get(dimension);
			Split splitAfter = splitsAfter.get(dimension);
			replaceCohort(place, TileFamily.EVERYTHING, splitBefore, splitAfter, seenBefore, seenAfter);
			replaceCohort(place, TileFamily.ACTIVITY_DAYS, splitBefore, splitAfter, activeBefore, activeAfter);
		}
		if (before == after) {
			return;
		}
		replaceDays(place, TileFamily.EVERYTHING, seenBefore, seenAfter);
		replaceDays(place, TileFamily.ACTIVITY_DAYS, activeBefore, activeAfter);
		if (streams.size() > 1) {
			for (int stream = 0; stream < streams.size(); stream++) {
				replaceDays(place, TileFamily.selectionOfStream(stream), before.seenOn(1 << stream), after.seenOn(1 << stream));
			}
		}
		if (!Arrays.equals(before.days(), after.days()) || !Arrays.equals(before.entries(), after.entries())) {
			Series entries = series(TileFamily.ENTRIES, place, TileFamily.EVERYTHING);
			addEntries(entries, before, -1);
			addEntries(entries, after, 1);
		}
	}

	private void replaceDays(PlaceKey place, int selection, int[] before, int[] after) {
		int common = Arrays.mismatch(before, after);
		if (common < 0) {
			return;
		}
		Series days = series(TileFamily.DAYS, place, selection);
		Series cohorts = series(TileFamily.COHORT, place, selection);
		addDays(days, before, common, -1);
		addDays(days, after, common, 1);
		addCohort(cohorts, TileFamily.COHORT, before, Math.max(1, common), -1);
		addCohort(cohorts, TileFamily.COHORT, after, Math.max(1, common), 1);
	}

	private void replaceCohort(PlaceKey place, int selection, Split splitBefore, Split splitAfter, int[] before, int[] after) {
		int common = splitBefore.equals(splitAfter) ? Arrays.mismatch(before, after) : 0;
		if (common < 0) {
			return;
		}
		if (common < before.length) {
			addCohort(series(TileFamily.SPLIT_COHORT, place, selection, splitBefore), TileFamily.SPLIT_COHORT, before, common, -1);
		}
		if (common < after.length) {
			addCohort(series(TileFamily.SPLIT_COHORT, place, selection, splitAfter), TileFamily.SPLIT_COHORT, after, common, 1);
		}
	}

	private void addDays(Series days, int[] seen, int common, int sign) {
		for (int index = Math.max(0, common - 1); index < seen.length; index++) {
			if (seen[index] >= floorDay) {
				int gap = index + 1 < seen.length ? seen[index + 1] - seen[index] : TileFamily.NO_DAY;
				days.add(TileFamily.DAYS.firstSlotOf(seen[index]), seen[index] * TileFamily.GAP_STRIDE + gap, sign);
			}
		}
		if (common == 0 && seen.length > 0 && seen[0] >= floorDay) {
			days.add(TileFamily.DAYS.firstSlotOf(seen[0]), seen[0] * TileFamily.GAP_STRIDE, sign);
		}
	}

	private void addCohort(Series cohorts, TileFamily family, int[] seen, int start, int sign) {
		if (seen.length == 0 || seen[0] < floorDay) {
			return;
		}
		for (int index = start; index < seen.length; index++) {
			cohorts.add(family.firstSlotOf(seen[0]), seen[0] * TileFamily.GAP_STRIDE + seen[index] - seen[0], sign);
		}
	}

	private void addEntries(Series series, PlaceDays days, int sign) {
		boolean first = true;
		for (int index = 0; index < days.size(); index++) {
			int day = days.days()[index];
			if (days.entries()[index] == 0) {
				continue;
			}
			if (day >= floorDay) {
				series.add(TileFamily.ENTRIES.firstSlotOf(day), day * 2L, (long) sign * days.entries()[index]);
				if (first) {
					series.add(TileFamily.ENTRIES.firstSlotOf(day), day * 2L + 1, sign);
				}
			}
			first = false;
		}
	}

	private void replaceSessions(PlaceKey place, PlaceSessions before, PlaceSessions after) {
		int changed = before.firstDifference(after);
		if (changed < 0) {
			return;
		}
		if (before.differsOnlyInActivity(after)) {
			replaceActivity(place, before, after, changed);
			return;
		}
		int start = unrelatedBefore(before, after, changed);
		addSessions(place, TileFamily.EVERYTHING, null, before, start, -1);
		addSessions(place, TileFamily.EVERYTHING, null, after, start, 1);
		if (streams.size() > 1) {
			for (int stream = 0; stream < streams.size(); stream++) {
				int selection = TileFamily.selectionOfStream(stream);
				addSessions(place, selection, streams.get(stream), before, start, -1);
				addSessions(place, selection, streams.get(stream), after, start, 1);
			}
		}
	}

	private void replaceActivity(PlaceKey place, PlaceSessions before, PlaceSessions after, int changed) {
		for (int session = changed; session < after.size(); session++) {
			int index = session;
			forSelections(before.streams()[session], (selection) -> {
				Series time = series(TileFamily.TIME, place, selection);
				addTime(time, before.active(), before.firstActive(index), before.activeEnds()[index], TileFamily.ACTIVE, -1);
				addTime(time, after.active(), after.firstActive(index), after.activeEnds()[index], TileFamily.ACTIVE, 1);
			});
		}
	}

	private void forSelections(String streamId, IntConsumer consumer) {
		consumer.accept(TileFamily.EVERYTHING);
		int stream = streams.size() > 1 ? streams.indexOf(streamId) : -1;
		if (stream >= 0) {
			consumer.accept(TileFamily.selectionOfStream(stream));
		}
	}

	/**
	 * Finds where counting can begin so that nothing before it depends on what comes after: there every earlier session
	 * began on an earlier day and ended before the hour.
	 */
	private static int unrelatedBefore(PlaceSessions before, PlaceSessions after, int changed) {
		PlaceSessions longer = before.size() >= after.size() ? before : after;
		long[] latestEnds = new long[changed + 1];
		for (int session = 0; session < changed; session++) {
			latestEnds[session + 1] = Math.max(latestEnds[session], longer.ends()[session]);
		}
		for (int start = changed; start > 0; start--) {
			long at = Math.min(start < before.size() ? before.starts()[start] : Long.MAX_VALUE,
				start < after.size() ? after.starts()[start] : Long.MAX_VALUE);
			if (latestEnds[start] < Math.floorDiv(at, UtcDays.HOUR_MILLIS) * UtcDays.HOUR_MILLIS
				&& Math.floorDiv(longer.starts()[start - 1], UtcDays.DAY_MILLIS) < Math.floorDiv(at, UtcDays.DAY_MILLIS)) {
				return start;
			}
		}
		return 0;
	}

	private void addSessions(PlaceKey place, int selection, String streamId, PlaceSessions sessions, int start, int sign) {
		int count = 0;
		for (int session = start; session < sessions.size(); session++) {
			count += isOf(streamId, sessions, session) ? 1 : 0;
		}
		if (count == 0) {
			return;
		}
		addConnected(place, selection, streamId, sessions, start, sign);
		addTimes(place, selection, streamId, sessions, start, sign);
		addTotals(place, selection, streamId, sessions, start, sign);
	}

	private static boolean isOf(String streamId, PlaceSessions sessions, int session) {
		return streamId == null || streamId.equals(sessions.streams()[session]);
	}

	private void addConnected(PlaceKey place, int selection, String streamId, PlaceSessions sessions, int start, int sign) {
		long[] ranges = connectedTimes(streamId, sessions, start);
		if (ranges.length == 0) {
			return;
		}
		Series steps = series(TileFamily.STEPS, place, selection);
		Series crossings = series(TileFamily.CROSSINGS, place, selection);
		Series touches = series(TileFamily.TOUCHES, place, selection);
		boolean isRunning = ranges[ranges.length - 1] == TrackedSession.RUNNING;
		long runningHour = isRunning ? ranges[ranges.length - 2] / UtcDays.HOUR_MILLIS : Long.MAX_VALUE;
		long floorMs = floorDay * UtcDays.DAY_MILLIS;
		long nextHour = (long) floorDay * UtcDays.DAY_HOURS;
		for (int range = 0; range < ranges.length; range += 2) {
			long from = ranges[range];
			long until = ranges[range + 1];
			if (from >= floorMs) {
				steps.add((int) (from / UtcDays.HOUR_MILLIS), from % UtcDays.HOUR_MILLIS, sign);
			}
			if (until == TrackedSession.RUNNING) {
				series(TileFamily.OPEN, place, selection).add(0, from * TileFamily.OPEN_STRIDE + TileFamily.OPEN_ACTOR, sign);
				continue;
			}
			if (until >= floorMs) {
				steps.add((int) (until / UtcDays.HOUR_MILLIS), until % UtcDays.HOUR_MILLIS, -sign);
			}
			for (long day = Math.max(floorDay, from / UtcDays.DAY_MILLIS + 1); day * UtcDays.DAY_MILLIS <= until; day++) {
				crossings.add(TileFamily.CROSSINGS.firstSlotOf(day), day, sign);
			}
			long firstHour = Math.max(nextHour, from / UtcDays.HOUR_MILLIS);
			for (long hour = firstHour; hour * UtcDays.HOUR_MILLIS < until && hour < runningHour; hour++) {
				touches.add(TileFamily.TOUCHES.firstSlotOf(hour / UtcDays.DAY_HOURS), hour, sign);
				nextHour = hour + 1;
			}
		}
	}

	/**
	 * Puts together the times an actor was connected in any of its sessions.
	 *
	 * @return pairs of start and end, ascending, that neither overlap nor touch
	 */
	private static long[] connectedTimes(String streamId, PlaceSessions sessions, int start) {
		long[] ranges = new long[2 * (sessions.connected().length / 2 - sessions.firstConnected(start))];
		int length = 0;
		for (int session = start; session < sessions.size(); session++) {
			if (!isOf(streamId, sessions, session)) {
				continue;
			}
			for (int range = sessions.firstConnected(session); range < sessions.connectedEnds()[session]; range++) {
				long from = sessions.connected()[2 * range];
				long until = sessions.connected()[2 * range + 1];
				if (from == until) {
					continue;
				}
				int position = length;
				while (position > 0 && ranges[position - 2] > from) {
					ranges[position] = ranges[position - 2];
					ranges[position + 1] = ranges[position - 1];
					position -= 2;
				}
				ranges[position] = from;
				ranges[position + 1] = until;
				length += 2;
			}
		}
		int merged = 0;
		for (int range = 0; range < length; range += 2) {
			if (merged > 0 && ranges[range] <= ranges[merged - 1]) {
				ranges[merged - 1] = Math.max(ranges[merged - 1], ranges[range + 1]);
			} else {
				ranges[merged++] = ranges[range];
				ranges[merged++] = ranges[range + 1];
			}
		}
		return Arrays.copyOf(ranges, merged);
	}

	private void addTimes(PlaceKey place, int selection, String streamId, PlaceSessions sessions, int start, int sign) {
		Series time = series(TileFamily.TIME, place, selection);
		for (int session = start; session < sessions.size(); session++) {
			if (!isOf(streamId, sessions, session)) {
				continue;
			}
			boolean measured = activityStreams.contains(sessions.streams()[session]);
			int first = sessions.firstConnected(session);
			int end = sessions.connectedEnds()[session];
			if (first < end && sessions.connected()[2 * end - 1] == TrackedSession.RUNNING) {
				end--;
				Series open = series(TileFamily.OPEN, place, selection);
				long from = sessions.connected()[2 * end] * TileFamily.OPEN_STRIDE;
				open.add(0, from + TileFamily.OPEN_SESSION, sign);
				if (measured) {
					open.add(0, from + TileFamily.OPEN_MEASURED_SESSION, sign);
				}
			}
			addTime(time, sessions.connected(), first, end, TileFamily.CONNECTED, sign);
			if (measured) {
				addTime(time, sessions.connected(), first, end, TileFamily.MEASURED, sign);
			}
			addTime(time, sessions.active(), sessions.firstActive(session), sessions.activeEnds()[session], TileFamily.ACTIVE, sign);
		}
	}

	private void addTime(Series time, long[] ranges, int first, int end, int kind, int sign) {
		for (int range = first; range < end; range++) {
			long from = ranges[2 * range];
			long until = ranges[2 * range + 1];
			for (long day = Math.max(floorDay, from / UtcDays.DAY_MILLIS); day * UtcDays.DAY_MILLIS < until; day++) {
				long spent = Math.min(until, (day + 1) * UtcDays.DAY_MILLIS) - Math.max(from, day * UtcDays.DAY_MILLIS);
				time.add(TileFamily.TIME.firstSlotOf(day), day * TileFamily.TIME_STRIDE + kind, sign * spent);
			}
		}
	}

	private void addTotals(PlaceKey place, int selection, String streamId, PlaceSessions sessions, int start, int sign) {
		Series totals = series(TileFamily.SESSIONS, place, selection);
		Series starters = series(TileFamily.STARTERS, place, selection);
		Series firsts = series(TileFamily.FIRST_SESSIONS, place, selection);
		Series lengths = series(TileFamily.LENGTHS, place, selection);
		int lastJoinedDay = dayBefore(streamId, sessions, start, PlaceSessions.CENSORED);
		int lastDay = dayBefore(streamId, sessions, start, 0);
		for (int session = start; session < sessions.size(); session++) {
			if (!isOf(streamId, sessions, session)) {
				continue;
			}
			int day = (int) (sessions.starts()[session] / UtcDays.DAY_MILLIS);
			int flags = sessions.flags()[session];
			boolean isCensored = (flags & PlaceSessions.CENSORED) != 0;
			if (day < floorDay) {
				lastDay = day;
				lastJoinedDay = isCensored ? lastJoinedDay : day;
				continue;
			}
			boolean isLive = (flags & PlaceSessions.LIVE) != 0;
			boolean isEstimated = (flags & PlaceSessions.ESTIMATED) != 0;
			long length = PlaceSessions.total(sessions.connected(), sessions.firstConnected(session),
				sessions.connectedEnds()[session]);
			int slot = TileFamily.SESSIONS.firstSlotOf(day);
			long item = (long) day * TileFamily.SESSION_STRIDE;
			if (isCensored) {
				totals.add(slot, item + TileFamily.SESSIONS_CENSORED, sign);
			} else {
				totals.add(slot, item + TileFamily.SESSIONS_JOINED, sign);
				if (isLive) {
					totals.add(slot, item + TileFamily.SESSIONS_OPEN, sign);
				} else {
					int lengthClass = TileFamily.lengthClass(length);
					totals.add(slot, item + TileFamily.SESSIONS_OF_LENGTH + lengthClass, sign);
					totals.add(slot, item + TileFamily.SESSIONS_ENDED_MILLIS, sign * length);
					lengths.add(TileFamily.lengthSlot(lengthClass, day), length, sign);
					if (isEstimated) {
						totals.add(slot, item + TileFamily.SESSIONS_ESTIMATED, sign);
					}
				}
			}
			if (!isCensored && day != lastJoinedDay) {
				starters.add(TileFamily.STARTERS.firstSlotOf(day), day * TileFamily.GAP_STRIDE + gapBack(day, lastJoinedDay), sign);
				lastJoinedDay = day;
			}
			if (day != lastDay) {
				int endClass = isCensored ? TileFamily.FIRST_CENSORED : isLive ? TileFamily.FIRST_OPEN
					: TileFamily.FIRST_ENDED + 2 * firstSessionBucket(length) + (isEstimated ? 1 : 0);
				firsts.add(TileFamily.FIRST_SESSIONS.firstSlotOf(day),
					(day * TileFamily.GAP_STRIDE + gapBack(day, lastDay)) * TileFamily.FIRST_STRIDE + endClass, sign);
				lastDay = day;
			}
		}
	}

	/**
	 * @return the day of the last session before a position that has none of the flags, -1 without one
	 */
	private static int dayBefore(String streamId, PlaceSessions sessions, int position, int excludedFlags) {
		for (int session = position - 1; session >= 0; session--) {
			if (isOf(streamId, sessions, session) && (sessions.flags()[session] & excludedFlags) == 0) {
				return (int) (sessions.starts()[session] / UtcDays.DAY_MILLIS);
			}
		}
		return -1;
	}

	private static int gapBack(int day, int dayBefore) {
		return dayBefore < 0 ? TileFamily.NO_DAY : day - dayBefore;
	}

	private static int firstSessionBucket(long length) {
		int bucket = FIRST_SESSION_EDGES.size() - 1;
		while (length < FIRST_SESSION_EDGES.get(bucket)) {
			bucket--;
		}
		return bucket;
	}
}
