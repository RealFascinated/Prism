package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.analytics.actor.tile.Tile;
import cc.fascinated.prism.analytics.actor.tile.TileFamily;
import cc.fascinated.prism.analytics.actor.tile.TileStore;
import cc.fascinated.prism.analytics.actor.tile.TileStore.TileRange;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.presence.PresenceWindow;
import cc.fascinated.prism.common.time.UtcDays;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Reads how many actors were connected at each moment. An actor that was connected at the watermark counts as connected
 * from then on, so an answer is cut at its horizon.
 */
@Component
public class PresenceReader {

	private final TileStore tileStore;

	public PresenceReader(TileStore tileStore) {
		this.tileStore = tileStore;
	}

	/**
	 * The timelines of the partitions that had the most actors at once.
	 *
	 * @param timelines the timelines by partition, the one with the highest peak first
	 * @param total     how many partitions ever had an actor
	 */
	record Ranked(Map<String, PresenceTimeline> timelines, long total) {
	}

	/**
	 * What one place saw over time.
	 *
	 * @param timeline how many actors were connected when
	 * @param spent    the time they spent by day since 1970; a day nobody was connected on is missing
	 */
	record Lifecycle(PresenceTimeline timeline, Map<Long, TimeSpent> spent) {
	}

	/**
	 * The time actors spent on one day.
	 *
	 * @param connectedMs how long they were connected, added up
	 * @param activeMs    how long they were active
	 * @param measured    whether somebody was connected on a stream that reports active time
	 */
	record TimeSpent(long connectedMs, long activeMs, boolean measured) {
	}

	/**
	 * Reads the timeline of one place.
	 *
	 * @param scan      the pinned revision and the first day that is read
	 * @param partition the partition, or {@code null} for all of them together
	 * @param window    what is reported
	 */
	PresenceTimeline timeline(ActorScan scan, String partition, PresenceWindow window) {
		PresenceLevels levels = new PresenceLevels(window, scan.scanFrom().toEpochDay());
		return levels.timeline(read(scan.pins(), levels.ranges(partition, TileFamily.EVERYTHING)));
	}

	/**
	 * Reads the timelines of the partitions with the highest peak up to the horizon, ties by name.
	 *
	 * @param scan   the pinned revision and the first day that is read
	 * @param window what is reported
	 * @param limit  the most partitions to return
	 */
	Ranked ranked(ActorScan scan, PresenceWindow window, int limit) {
		List<String> ranking = ranking(scan, window);
		List<String> chosen = ranking.subList(0, Math.min(limit, ranking.size()));
		Map<String, PresenceTimeline> timelines = new LinkedHashMap<>();
		if (chosen.isEmpty()) {
			return new Ranked(timelines, 0);
		}
		PresenceLevels levels = new PresenceLevels(window, scan.scanFrom().toEpochDay());
		List<TileRange> ranges = new ArrayList<>();
		chosen.forEach((partition) -> ranges.addAll(levels.ranges(partition, TileFamily.EVERYTHING)));
		List<Map<Integer, Tile>> tiles = read(scan.pins(), ranges);
		int perPartition = ranges.size() / chosen.size();
		for (int index = 0; index < chosen.size(); index++) {
			timelines.put(chosen.get(index),
				levels.timeline(tiles.subList(index * perPartition, (index + 1) * perPartition)));
		}
		return new Ranked(timelines, ranking.size());
	}

	/**
	 * Orders the partitions by how many actors they ever had at once. For the days before the horizon's the highest level
	 * is stored, as the difference to the level the day began with.
	 */
	private List<String> ranking(ActorScan scan, PresenceWindow window) {
		long firstDay = scan.scanFrom().toEpochDay();
		long horizonDay = Math.floorDiv(window.lastHour(), UtcDays.DAY_HOURS);
		if (horizonDay < firstDay) {
			return List.of();
		}
		List<TileRange> ranges = List.of(TileRange.ofDays(TileFamily.OPEN, "", TileFamily.EVERYTHING, 0, 0),
			TileRange.ofDays(TileFamily.CROSSINGS, "", TileFamily.EVERYTHING, firstDay, horizonDay),
			TileRange.ofDays(TileFamily.HIGHEST, "", TileFamily.EVERYTHING, 0, 0),
			TileRange.ofDays(TileFamily.PEAKS, "", TileFamily.EVERYTHING, horizonDay, horizonDay),
			TileRange.ofHours("", TileFamily.EVERYTHING, window.lastHour(), window.lastHour()));
		Map<String, Long> peaks = new HashMap<>();
		tileStore.readPartitions(scan.pins().build(), scan.pins().revision(), ranges).forEach((partition, tiles) ->
			peaks.put(partition, highest(window, firstDay, horizonDay, tiles)));
		peaks.values().removeIf((peak) -> peak <= 0);
		return peaks.entrySet().stream()
			.sorted(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()))
			.map(Map.Entry::getKey).toList();
	}

	private static long highest(PresenceWindow window, long firstDay, long horizonDay, List<Map<Integer, Tile>> tiles) {
		Tile open = tiles.get(0).getOrDefault(0, Tile.EMPTY);
		Map<Integer, Tile> crossings = tiles.get(1);
		Tile highestOfDays = tiles.get(2).getOrDefault(0, Tile.EMPTY);
		long peak = 0;
		for (long day = firstDay; day < horizonDay; day++) {
			peak = Math.max(peak, highestOfDays.countOf(day)
				+ PresenceLevels.levelBefore(day, PresenceLevels.tileOf(TileFamily.CROSSINGS, crossings, day), open));
		}
		long level = PresenceLevels.levelBefore(horizonDay,
			PresenceLevels.tileOf(TileFamily.CROSSINGS, crossings, horizonDay), open);
		Tile peaks = PresenceLevels.tileOf(TileFamily.PEAKS, tiles.get(3), horizonDay);
		for (long hour = horizonDay * UtcDays.DAY_HOURS; hour < window.lastHour(); hour++) {
			peak = Math.max(peak, level + peaks.countOf(hour * TileFamily.PEAKS_STRIDE + TileFamily.PEAK));
			level += peaks.countOf(hour * TileFamily.PEAKS_STRIDE + TileFamily.NET);
		}
		PresenceTimeline lastHour = new PresenceTimeline(window);
		PresenceLevels.addSteps(lastHour, window.lastHour(), level,
			tiles.get(4).getOrDefault((int) window.lastHour(), Tile.EMPTY));
		return Math.max(peak, lastHour.highest());
	}

	/**
	 * Reads the timeline of one place and the time its actors spent.
	 *
	 * @param scan      the pinned revision and the first day that is read
	 * @param partition the partition, or {@code null} for all of them together
	 * @param selection the stream, a selection of {@link TileFamily}
	 * @param window    what is reported; its horizon is the watermark
	 */
	Lifecycle lifecycle(ActorScan scan, String partition, int selection, PresenceWindow window) {
		long firstDay = Math.floorDiv(window.firstHour(), UtcDays.DAY_HOURS);
		long lastDay = Math.floorDiv(window.endHour() - 1, UtcDays.DAY_HOURS);
		PresenceLevels levels = new PresenceLevels(window, scan.scanFrom().toEpochDay());
		List<TileRange> ranges = new ArrayList<>(levels.ranges(partition, selection));
		ranges.add(TileRange.ofDays(TileFamily.TIME, partition, selection, firstDay, lastDay));
		List<Map<Integer, Tile>> tiles = read(scan.pins(), ranges);
		Tile open = tiles.getFirst().getOrDefault(0, Tile.EMPTY);
		Map<Long, TimeSpent> spent = new HashMap<>();
		for (long day = Math.max(firstDay, scan.scanFrom().toEpochDay()); day <= lastDay; day++) {
			Tile time = PresenceLevels.tileOf(TileFamily.TIME, tiles.getLast(), day);
			long item = day * TileFamily.TIME_STRIDE;
			long active = time.countOf(item + TileFamily.ACTIVE);
			long connected = time.countOf(item + TileFamily.CONNECTED)
				+ runningTime(open, TileFamily.OPEN_SESSION, day, window.horizon());
			long measured = time.countOf(item + TileFamily.MEASURED)
				+ runningTime(open, TileFamily.OPEN_MEASURED_SESSION, day, window.horizon());
			if (connected > 0 || active > 0) {
				spent.put(day, new TimeSpent(connected, active, measured > 0 || active > 0));
			}
		}
		return new Lifecycle(levels.timeline(tiles), spent);
	}

	/**
	 * Adds up what the running sessions contribute to a day.
	 */
	private static long runningTime(Tile open, int kind, long day, long horizon) {
		long from = TimeUnit.DAYS.toMillis(day);
		long until = Math.min(TimeUnit.DAYS.toMillis(day + 1), horizon);
		long total = 0;
		for (int index = 0; index < open.size() && open.item(index) / TileFamily.OPEN_STRIDE < until; index++) {
			if (open.item(index) % TileFamily.OPEN_STRIDE == kind) {
				total += open.count(index) * (until - Math.max(from, open.item(index) / TileFamily.OPEN_STRIDE));
			}
		}
		return total;
	}

	/**
	 * Counts the actors that were connected at any time in each hour of a window.
	 *
	 * @param scan      the pinned revision and the first day that is read
	 * @param partition the partition, or {@code null} for all of them together
	 * @param selection the stream, a selection of {@link TileFamily}
	 * @param window    what is reported
	 * @return the actors by hour since 1970; an hour without any is missing
	 */
	Map<Long, Long> actorsByHour(ActorScan scan, String partition, int selection, PresenceWindow window) {
		List<Map<Integer, Tile>> tiles = read(scan.pins(), List.of(
			TileRange.ofDays(TileFamily.OPEN, partition, selection, 0, 0),
			TileRange.ofDays(TileFamily.TOUCHES, partition, selection, Math.floorDiv(window.firstHour(), UtcDays.DAY_HOURS),
				Math.floorDiv(window.endHour() - 1, UtcDays.DAY_HOURS))));
		Tile open = tiles.getFirst().getOrDefault(0, Tile.EMPTY);
		Map<Long, Long> actors = new TreeMap<>();
		long running = 0;
		int next = 0;
		for (long hour = window.firstHour(); hour < window.endHour(); hour++) {
			for (; next < open.size() && open.item(next) / TileFamily.OPEN_STRIDE / UtcDays.HOUR_MILLIS <= hour; next++) {
				running += open.item(next) % TileFamily.OPEN_STRIDE == TileFamily.OPEN_ACTOR ? open.count(next) : 0;
			}
			long connected = running
				+ PresenceLevels.tileOf(TileFamily.TOUCHES, tiles.getLast(), hour / UtcDays.DAY_HOURS).countOf(hour);
			if (connected > 0) {
				actors.put(hour, connected);
			}
		}
		return actors;
	}

	private List<Map<Integer, Tile>> read(ActorPins pins, List<TileRange> ranges) {
		return tileStore.read(pins.build(), pins.revision(), ranges);
	}
}
