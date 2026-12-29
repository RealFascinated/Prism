package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.tile.Tile;
import cc.fascinated.prism.analytics.actor.tile.TileFamily;
import cc.fascinated.prism.analytics.actor.tile.TileStore.TileRange;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.PresenceWindow;
import cc.fascinated.prism.common.time.UtcDays;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

/**
 * Turns the stored counts of one place into its timeline. The level before a midnight is stored, and from there on every
 * hour says how it changes the level and how high it gets inside. The hours a window cuts are followed step by step.
 */
final class PresenceLevels {

	private static final int TILES_PER_STRETCH = 2;

	private final PresenceWindow window;
	private final List<Stretch> stretches = new ArrayList<>();
	private final List<Stretch> cutHours = new ArrayList<>();

	/**
	 * Days or hours that follow each other.
	 */
	private record Stretch(long first, long last) {
	}

	/**
	 * @param window   what is reported
	 * @param firstDay the first day that is known completely, in days since 1970; before it nobody is reported
	 */
	PresenceLevels(PresenceWindow window, long firstDay) {
		this.window = window;
		long lastDay = Math.floorDiv(window.endHour() - 1, UtcDays.DAY_HOURS);
		addTo(stretches, Math.max(firstDay, Math.floorDiv(window.firstHour(), UtcDays.DAY_HOURS)), lastDay);
		long horizonDay = Math.floorDiv(window.lastHour(), UtcDays.DAY_HOURS);
		addTo(stretches, Math.max(firstDay, Math.max(lastDay + 1, horizonDay)), horizonDay);
		LongStream.concat(LongStream.range(window.firstHour(), window.endHour()), LongStream.of(window.lastHour()))
			.filter((hour) -> window.isCut(hour) && hour >= firstDay * UtcDays.DAY_HOURS).distinct()
			.forEach((hour) -> addTo(cutHours, hour, hour));
	}

	private static void addTo(List<Stretch> stretches, long first, long last) {
		if (first > last) {
			return;
		}
		if (!stretches.isEmpty() && stretches.getLast().last + 1 == first) {
			stretches.set(stretches.size() - 1, new Stretch(stretches.getLast().first, last));
		} else {
			stretches.add(new Stretch(first, last));
		}
	}

	/**
	 * Names the tiles {@link #timeline} needs.
	 *
	 * @param partition the partition, or {@code null} for all of them together
	 * @param selection the stream, a selection of {@link TileFamily}
	 */
	List<TileRange> ranges(String partition, int selection) {
		List<TileRange> ranges = new ArrayList<>();
		ranges.add(TileRange.ofDays(TileFamily.OPEN, partition, selection, 0, 0));
		for (Stretch days : stretches) {
			ranges.add(TileRange.ofDays(TileFamily.CROSSINGS, partition, selection, days.first, days.first));
			ranges.add(TileRange.ofDays(TileFamily.PEAKS, partition, selection, days.first, days.last));
		}
		for (Stretch hours : cutHours) {
			ranges.add(TileRange.ofHours(partition, selection, hours.first, hours.last));
		}
		return ranges;
	}

	/**
	 * @param tiles the tiles of {@link #ranges}, in the same order
	 * @return how many actors were connected when
	 */
	PresenceTimeline timeline(List<Map<Integer, Tile>> tiles) {
		PresenceTimeline timeline = new PresenceTimeline(window);
		Tile open = tiles.getFirst().getOrDefault(0, Tile.EMPTY);
		int next = 1 + TILES_PER_STRETCH * stretches.size();
		List<Map<Integer, Tile>> steps = tiles.subList(next, next + cutHours.size());
		for (int index = 0; index < stretches.size(); index++) {
			Stretch days = stretches.get(index);
			Tile crossings = tileOf(TileFamily.CROSSINGS, tiles.get(1 + TILES_PER_STRETCH * index), days.first);
			Map<Integer, Tile> peaks = tiles.get(2 + TILES_PER_STRETCH * index);
			long level = levelBefore(days.first, crossings, open);
			for (long day = days.first; day <= days.last; day++) {
				level = addDay(timeline, day, level, tileOf(TileFamily.PEAKS, peaks, day), steps);
			}
		}
		return timeline;
	}

	/**
	 * @return how many were connected right before a day began
	 */
	static long levelBefore(long day, Tile crossings, Tile open) {
		long level = crossings.countOf(day);
		long midnight = TimeUnit.DAYS.toMillis(day);
		for (int index = 0; index < open.size() && open.item(index) / TileFamily.OPEN_STRIDE < midnight; index++) {
			level += open.item(index) % TileFamily.OPEN_STRIDE == TileFamily.OPEN_ACTOR ? open.count(index) : 0;
		}
		return level;
	}

	private long addDay(PresenceTimeline timeline, long day, long levelBefore, Tile peaks, List<Map<Integer, Tile>> steps) {
		long level = levelBefore;
		for (long hour = day * UtcDays.DAY_HOURS; hour < (day + 1) * UtcDays.DAY_HOURS && hour <= window.lastHour(); hour++) {
			long item = hour * TileFamily.PEAKS_STRIDE;
			boolean isReported = hour >= window.firstHour() && hour < window.endHour() || hour == window.lastHour();
			if (isReported && window.isCut(hour)) {
				addSteps(timeline, hour, level, stepsOf(hour, steps));
			} else if (isReported) {
				long start = hour * UtcDays.HOUR_MILLIS;
				timeline.add(start, start + UtcDays.HOUR_MILLIS, level + peaks.countOf(item + TileFamily.NET_AT_START),
					level + peaks.countOf(item + TileFamily.PEAK), start + peaks.countOf(item + TileFamily.PEAK_OFFSET));
			}
			level += peaks.countOf(item + TileFamily.NET);
		}
		return level;
	}

	private Tile stepsOf(long hour, List<Map<Integer, Tile>> steps) {
		for (int index = 0; index < cutHours.size(); index++) {
			if (hour >= cutHours.get(index).first && hour <= cutHours.get(index).last) {
				return steps.get(index).getOrDefault((int) hour, Tile.EMPTY);
			}
		}
		return Tile.EMPTY;
	}

	/**
	 * Adds an hour, split at every change.
	 *
	 * @param levelBefore how many were connected right before it
	 */
	static void addSteps(PresenceTimeline timeline, long hour, long levelBefore, Tile steps) {
		long start = hour * UtcDays.HOUR_MILLIS;
		long from = start;
		long level = levelBefore;
		for (int index = 0; index < steps.size(); index++) {
			long at = start + steps.item(index);
			timeline.add(from, at, level, level, from);
			level += steps.count(index);
			from = at;
		}
		timeline.add(from, start + UtcDays.HOUR_MILLIS, level, level, from);
	}

	static Tile tileOf(TileFamily family, Map<Integer, Tile> tiles, long day) {
		return tiles.getOrDefault(family.firstSlotOf(day), Tile.EMPTY);
	}
}
