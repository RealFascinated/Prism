package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.tile.DocumentTiles;
import cc.fascinated.prism.analytics.actor.tile.Split.Origin;
import cc.fascinated.prism.analytics.actor.tile.Split;
import cc.fascinated.prism.analytics.actor.tile.Tile;
import cc.fascinated.prism.analytics.actor.tile.TileFamily;
import cc.fascinated.prism.analytics.actor.tile.TileStore;
import cc.fascinated.prism.analytics.actor.tile.TileStore.TileRange;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPlan;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorScan;
import cc.fascinated.prism.analytics.query.compiler.actor.acquisition.ActorAcquisitionValue;
import cc.fascinated.prism.analytics.query.compiler.actor.daily.ActorDailyCounts;
import cc.fascinated.prism.analytics.query.compiler.actor.daily.ActorDailySql;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.ActorCohortCount;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.ActorCohortSql;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.RetentionCount;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.RetentionMatrixSpec;
import cc.fascinated.prism.analytics.query.compiler.actor.retention.RetentionMatrixSql;
import cc.fascinated.prism.analytics.query.dto.actor.PresenceResult;
import cc.fascinated.prism.analytics.query.service.actor.ActorCohortShaper.Counts;
import cc.fascinated.prism.analytics.query.service.actor.ActorCohortShaper.Group;
import cc.fascinated.prism.common.time.UtcDays;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * Answers the plans for which {@link ActorPlan#isCounted} holds from the stored counts over all actors.
 */
@Component
public class ActorCountReader {

	private final TileStore tileStore;

	public ActorCountReader(TileStore tileStore) {
		this.tileStore = tileStore;
	}

	/**
	 * What the sessions that began in a window add up to. A session whose start was not seen counts in no figure but its
	 * own.
	 *
	 * @param sessions  how many sessions began
	 * @param starters  how many actors began one
	 * @param averageMs the average connected time of those that ended, or {@code null} when none did
	 * @param medianMs  their median connected time, or {@code null}
	 * @param estimated how many of those that ended have no reported end
	 * @param open      how many still run
	 * @param censored  how many have no seen start
	 */
	record SessionTotals(long sessions, long starters, Double averageMs, Double medianMs, long estimated, long open,
		long censored) {
	}

	/**
	 * The first session each actor began in a window.
	 *
	 * @param buckets   the ended ones by connected time, one count for each of {@link DocumentTiles#FIRST_SESSION_EDGES}
	 * @param estimated how many of the ended ones have no reported end
	 * @param open      how many still run
	 * @param censored  how many have no seen start
	 */
	record FirstSessions(long[] buckets, long estimated, long open, long censored) {
	}

	/**
	 * @param plan a daily plan
	 * @param scan the days and the pinned revision
	 * @return the metrics of each day
	 */
	ActorDailyCounts daily(ActorPlan plan, ActorScan scan) {
		int longestWindow = ActorDailySql.longestWindow(plan);
		long firstDay = Math.max(scan.scanFrom().toEpochDay(), scan.firstDay().toEpochDay() - longestWindow + 1);
		long lastDay = scan.lastDay().toEpochDay();
		List<Map<Integer, Tile>> tiles = read(scan, List.of(
			TileRange.ofDays(TileFamily.DAYS, plan.partitionValue(), plan.daySelection(), firstDay, lastDay),
			TileRange.ofDays(TileFamily.ENTRIES, plan.partitionValue(), TileFamily.EVERYTHING, firstDay, lastDay)));
		ActorDailyShaper shaper = new ActorDailyShaper(scan, longestWindow);
		forEachOfDays(tiles.get(0), firstDay, lastDay, TileFamily.GAP_STRIDE, shaper::addActors);
		forEachOfDays(tiles.get(1), firstDay, lastDay, 2, (day, isNew, entries) ->
			shaper.addEntries(day, isNew == 0 ? entries : 0, isNew == 0 ? 0 : entries));
		return shaper.counts();
	}

	/**
	 * @param plan a cohort plan
	 * @param scan the days and the pinned revision
	 * @return a cell for every day, horizon and reported group
	 */
	List<ActorCohortCount> cohorts(ActorPlan plan, ActorScan scan) {
		return ActorCohortShaper.cells(plan, scan, plan.acquisitionDimension() == null
			? Map.of(ActorCohortShaper.ALL, wholeCohorts(plan, scan)) : splitCohorts(plan, scan));
	}

	private Map<Group, Counts> splitCohorts(ActorPlan plan, ActorScan scan) {
		long firstDay = scan.firstReadDay().toEpochDay();
		long lastDay = scan.lastDay().toEpochDay();
		Map<Group, Counts> groups = new HashMap<>();
		readSplits(scan, TileRange.ofDays(TileFamily.SPLIT_COHORT, plan.partitionValue(), plan.daySelection(), firstDay, lastDay),
			plan.acquisitionDimension()).forEach((split, tiles) -> {
				if (!isSelected(plan.acquisitionValue(), split)) {
					return;
				}
				Counts counts = groups.computeIfAbsent(groupOf(split, lastDay), (group) -> new Counts(plan, scan));
				forEachOfDays(tiles, firstDay, lastDay, TileFamily.GAP_STRIDE, (day, after, actors) -> {
					if (after == 0) {
						counts.addEntrants(day, actors);
					} else {
						counts.addReturned(day, after, actors);
					}
				});
			});
		return groups;
	}

	private static boolean isSelected(ActorAcquisitionValue selected, Split split) {
		return selected == null || selected.present() == (split.origin() == Origin.NAMED)
			&& (!selected.present() || selected.value().equals(split.value()));
	}

	private static Group groupOf(Split split, long lastDay) {
		return switch (split.origin()) {
			case NAMED -> new Group(ActorCohortSql.VALUE, split.value());
			case UNNAMED -> new Group(ActorCohortSql.UNKNOWN, "");
			case ENTERED, UNSEEN -> new Group(split.enteredBefore(lastDay + 1) ? ActorCohortSql.INCOMPLETE
				: ActorCohortSql.UNATTRIBUTED, "");
		};
	}

	private Counts wholeCohorts(ActorPlan plan, ActorScan scan) {
		long firstDay = scan.firstReadDay().toEpochDay();
		long lastDay = scan.lastDay().toEpochDay();
		List<Map<Integer, Tile>> tiles = daysAndReturns(plan, scan, firstDay, lastDay);
		Counts counts = new Counts(plan, scan);
		forEachOfDays(tiles.get(0), firstDay, lastDay, TileFamily.GAP_STRIDE, (day, gap, actors) -> {
			if (gap == 0) {
				counts.addEntrants(day, actors);
			} else {
				counts.addGap(day, gap, actors);
			}
		});
		forEachOfDays(tiles.get(1), firstDay, lastDay, TileFamily.GAP_STRIDE, counts::addReturned);
		return counts;
	}

	private List<Map<Integer, Tile>> daysAndReturns(ActorPlan plan, ActorScan scan, long firstDay, long lastDay) {
		return read(scan, List.of(
			TileRange.ofDays(TileFamily.DAYS, plan.partitionValue(), plan.daySelection(), firstDay, lastDay),
			TileRange.ofDays(TileFamily.COHORT, plan.partitionValue(), plan.daySelection(), firstDay, lastDay)));
	}

	/**
	 * @param plan         a plan of cohorts by active day
	 * @param scan         the days and the pinned revision
	 * @param spec         a matrix that {@link RetentionMatrixSpec#isCounted is counted}
	 * @param periodStarts the first days of the wanted periods, ascending and not empty
	 * @return how many actors were first seen on each day of the periods, and how many of them came back after how long, by
	 *     where they came from when the matrix is split
	 */
	List<RetentionCount> retention(ActorPlan plan, ActorScan scan, RetentionMatrixSpec spec, List<LocalDate> periodStarts) {
		long firstDay = periodStarts.getFirst().toEpochDay();
		long lastDay = spec.period().next(periodStarts.getLast()).toEpochDay() - 1;
		if (spec.split() != null) {
			return splitRetention(plan, scan, spec, firstDay, lastDay);
		}
		List<Map<Integer, Tile>> tiles = daysAndReturns(plan, scan, firstDay, lastDay);
		List<RetentionCount> counts = new ArrayList<>();
		addRetention(counts, "", "", tiles.get(0), firstDay, lastDay, 0);
		addRetention(counts, "", "", tiles.get(1), firstDay, lastDay, spec.horizonDays());
		return counts;
	}

	private List<RetentionCount> splitRetention(ActorPlan plan, ActorScan scan, RetentionMatrixSpec spec, long firstDay,
		long lastDay) {
		List<RetentionCount> counts = new ArrayList<>();
		readSplits(scan, TileRange.ofDays(TileFamily.SPLIT_COHORT, plan.partitionValue(), plan.daySelection(), firstDay, lastDay),
			spec.split()).forEach((split, tiles) -> {
				String state = switch (split.origin()) {
					case NAMED -> RetentionMatrixSql.VALUE;
					case UNNAMED -> RetentionMatrixSql.NONE;
					case ENTERED, UNSEEN -> RetentionMatrixSql.UNKNOWN;
				};
				addRetention(counts, state, split.value(), tiles, firstDay, lastDay, spec.horizonDays());
			});
		return counts;
	}

	private static void addRetention(List<RetentionCount> counts, String state, String value, Map<Integer, Tile> tiles,
		long firstDay, long lastDay, int longestGap) {
		forEachOfDays(tiles, firstDay, lastDay, TileFamily.GAP_STRIDE, (day, gap, actors) -> {
			if (gap <= longestGap) {
				counts.add(new RetentionCount(state, value, day * RetentionMatrixSql.DAY_STRIDE + gap, actors));
			}
		});
	}

	/**
	 * @param scan      the pinned revision
	 * @param partition the partition, {@code null} for the whole project
	 * @param from      the start of the range, in epoch milliseconds
	 * @param until     its exclusive end
	 * @return how many actors were seen for the first time in the range, or for a partition connected to it for the first time
	 */
	long firstObserved(ActorScan scan, String partition, long from, long until) {
		if (from >= until) {
			return 0;
		}
		long firstWhole = Math.ceilDiv(from, UtcDays.DAY_MILLIS);
		long endOfWhole = Math.floorDiv(until, UtcDays.DAY_MILLIS);
		List<TileRange> ranges = new ArrayList<>();
		for (long day : new TreeSet<>(List.of(Math.floorDiv(from, UtcDays.DAY_MILLIS), endOfWhole))) {
			ranges.add(TileRange.ofDays(TileFamily.FIRST_AT, partition, TileFamily.EVERYTHING, day, day));
		}
		if (firstWhole < endOfWhole) {
			ranges.add(TileRange.ofDays(TileFamily.FIRST, partition, TileFamily.EVERYTHING, firstWhole, endOfWhole - 1));
		}
		long[] actors = new long[1];
		List<Map<Integer, Tile>> tiles = read(scan, ranges);
		for (int range = 0; range < ranges.size(); range++) {
			if (ranges.get(range).family() == TileFamily.FIRST) {
				forEach(tiles.get(range), firstWhole, endOfWhole, (day, count) -> actors[0] += count);
				continue;
			}
			long day = ranges.get(range).firstSlot();
			boolean isWhole = day >= firstWhole && day < endOfWhole;
			forEach(tiles.get(range), from - day * UtcDays.DAY_MILLIS, until - day * UtcDays.DAY_MILLIS,
				(offset, count) -> actors[0] += isWhole ? 0 : count);
		}
		return actors[0];
	}

	/**
	 * Where the actors came from that were seen by an instant.
	 *
	 * @param total      how many actors there are
	 * @param incomplete how many of them entered without anything saying yet where they came from
	 * @param groups     the others by value, {@code null} for those without one, the largest first
	 */
	record Origins(long total, long incomplete, List<PresenceResult.Group> groups) {
	}

	/**
	 * Counts all actors of a place by an acquisition dimension. For a partition the days of the first connections are
	 * stored by origin, but not the instants, so an instant in the middle of a day that had more of them cannot be answered.
	 *
	 * @param scan      the pinned revision, and the instant to answer for
	 * @param partition the partition, {@code null} for the whole project
	 * @param dimension the acquisition dimension
	 * @return the counts, or nothing when they cannot tell
	 */
	Optional<Origins> origins(ActorScan scan, String partition, String dimension) {
		long endDay = scan.relationEnd().toEpochDay();
		long horizon = scan.receiptUntil().toEpochMilli();
		if (partition != null && firstObserved(scan, partition, horizon, endDay * UtcDays.DAY_MILLIS) > 0) {
			return Optional.empty();
		}
		long incomplete = 0;
		long total = 0;
		Map<String, Long> named = new HashMap<>();
		long unnamed = 0;
		for (Map.Entry<Split, Map<Integer, Tile>> split : readSplits(scan, TileRange.ofDays(TileFamily.FIRST, partition,
			TileFamily.EVERYTHING, 0, endDay - 1), dimension).entrySet()) {
			long[] actors = new long[1];
			forEach(split.getValue(), 0, endDay, (day, count) -> actors[0] += count);
			total += actors[0];
			if (split.getKey().origin() == Origin.NAMED) {
				named.merge(split.getKey().value(), actors[0], Long::sum);
			} else if (split.getKey().enteredBefore(endDay)) {
				incomplete += actors[0];
			} else {
				unnamed += actors[0];
			}
		}
		List<PresenceResult.Group> groups = new ArrayList<>();
		if (unnamed > 0) {
			groups.add(new PresenceResult.Group(null, unnamed));
		}
		named.entrySet().stream().filter((group) -> group.getValue() > 0)
			.sorted((first, second) -> Arrays.compareUnsigned(first.getKey().getBytes(StandardCharsets.UTF_8),
				second.getKey().getBytes(StandardCharsets.UTF_8)))
			.forEach((group) -> groups.add(new PresenceResult.Group(group.getKey(), group.getValue())));
		groups.sort(Comparator.comparingLong(PresenceResult.Group::count).reversed());
		return Optional.of(new Origins(total, incomplete, groups));
	}

	/**
	 * @param plan the plan, which carries the place and the stream
	 * @param scan the days and the pinned revision
	 */
	SessionTotals sessions(ActorPlan plan, ActorScan scan) {
		long firstDay = scan.firstReadDay().toEpochDay();
		long lastDay = scan.lastDay().toEpochDay();
		List<Map<Integer, Tile>> tiles = read(scan, List.of(
			TileRange.ofDays(TileFamily.SESSIONS, plan.partitionValue(), plan.sessionSelection(), firstDay, lastDay),
			TileRange.ofDays(TileFamily.STARTERS, plan.partitionValue(), plan.sessionSelection(), firstDay, lastDay)));
		long[] totals = new long[TileFamily.SESSION_STRIDE];
		forEachOfDays(tiles.get(0), firstDay, lastDay, TileFamily.SESSION_STRIDE, (_, code, count) -> totals[code] += count);
		long[] starters = new long[1];
		forEachOfDays(tiles.get(1), firstDay, lastDay, TileFamily.GAP_STRIDE, (day, gap, count) ->
			starters[0] += isFirstSince(firstDay, day, gap) ? count : 0);
		long ended = 0;
		for (int lengthClass = 0; lengthClass < TileFamily.LENGTH_CLASSES; lengthClass++) {
			ended += totals[TileFamily.SESSIONS_OF_LENGTH + lengthClass];
		}
		return new SessionTotals(totals[TileFamily.SESSIONS_JOINED], starters[0],
			ended == 0 ? null : (double) totals[TileFamily.SESSIONS_ENDED_MILLIS] / ended,
			ended == 0 ? null : median(plan, scan, totals, ended, firstDay, lastDay), totals[TileFamily.SESSIONS_ESTIMATED],
			totals[TileFamily.SESSIONS_OPEN], totals[TileFamily.SESSIONS_CENSORED]);
	}

	/**
	 * @param plan the plan, which carries the place and the stream
	 * @param scan the days and the pinned revision
	 */
	FirstSessions firstSessions(ActorPlan plan, ActorScan scan) {
		long firstDay = scan.firstReadDay().toEpochDay();
		long lastDay = scan.lastDay().toEpochDay();
		long[] counts = new long[TileFamily.FIRST_STRIDE];
		forEachOfDays(read(scan, List.of(TileRange.ofDays(TileFamily.FIRST_SESSIONS, plan.partitionValue(),
			plan.sessionSelection(), firstDay, lastDay))).getFirst(), firstDay, lastDay,
			TileFamily.GAP_STRIDE * TileFamily.FIRST_STRIDE, (day, code, count) -> counts[code % TileFamily.FIRST_STRIDE] +=
				isFirstSince(firstDay, day, code / TileFamily.FIRST_STRIDE) ? count : 0);
		long[] buckets = new long[DocumentTiles.FIRST_SESSION_EDGES.size()];
		long estimated = 0;
		for (int bucket = 0; bucket < buckets.length; bucket++) {
			long estimatedEnds = counts[TileFamily.FIRST_ENDED + 2 * bucket + 1];
			buckets[bucket] = counts[TileFamily.FIRST_ENDED + 2 * bucket] + estimatedEnds;
			estimated += estimatedEnds;
		}
		return new FirstSessions(buckets, estimated, counts[TileFamily.FIRST_OPEN], counts[TileFamily.FIRST_CENSORED]);
	}

	/**
	 * Tells whether an actor's earlier day lies before a window.
	 *
	 * @param firstDay the first day of the window
	 * @param day      a day of the window
	 * @param gap      how many days before it the actor's earlier one was
	 */
	private static boolean isFirstSince(long firstDay, long day, int gap) {
		return gap == TileFamily.NO_DAY || day - gap < firstDay;
	}

	/**
	 * Finds the median length. The counts by magnitude tell which magnitude it has, and only the lengths of that one are
	 * read.
	 */
	private double median(ActorPlan plan, ActorScan scan, long[] totals, long ended, long firstDay, long lastDay) {
		long lowRank = (ended - 1) / 2;
		long highRank = ended / 2;
		long low = lengthAt(plan, scan, totals, lowRank, firstDay, lastDay);
		return lowRank == highRank ? low : (low + lengthAt(plan, scan, totals, highRank, firstDay, lastDay)) / 2.0;
	}

	private long lengthAt(ActorPlan plan, ActorScan scan, long[] totals, long rank, long firstDay, long lastDay) {
		int lengthClass = 0;
		long skipped = rank;
		while (skipped >= totals[TileFamily.SESSIONS_OF_LENGTH + lengthClass]) {
			skipped -= totals[TileFamily.SESSIONS_OF_LENGTH + lengthClass];
			lengthClass++;
		}
		TreeMap<Long, Long> lengths = new TreeMap<>();
		TileRange days = TileRange.ofDays(TileFamily.SESSIONS, plan.partitionValue(), plan.sessionSelection(), firstDay, lastDay);
		read(scan, List.of(new TileRange(TileFamily.LENGTHS, days.scope(), days.partitionKey(), days.selection(),
			TileFamily.lengthSlot(lengthClass, firstDay), TileFamily.lengthSlot(lengthClass, lastDay)))).getFirst().values()
			.forEach((tile) -> addTo(lengths, tile));
		for (Map.Entry<Long, Long> length : lengths.entrySet()) {
			skipped -= length.getValue();
			if (skipped < 0) {
				return length.getKey();
			}
		}
		throw new IllegalStateException("The stored lengths do not add up to the stored counts");
	}

	private static void addTo(Map<Long, Long> lengths, Tile tile) {
		for (int index = 0; index < tile.size(); index++) {
			lengths.merge(tile.item(index), tile.count(index), Long::sum);
		}
	}

	private interface CountConsumer {

		void accept(long item, long count);
	}

	private interface DayCountConsumer {

		void accept(long day, int code, long count);
	}

	/**
	 * Goes through the counts of a range of days whose items are {@code day * stride + code}.
	 */
	private static void forEachOfDays(Map<Integer, Tile> tiles, long firstDay, long lastDay, long stride,
		DayCountConsumer consumer) {
		forEach(tiles, firstDay * stride, (lastDay + 1) * stride,
			(item, count) -> consumer.accept(item / stride, (int) (item % stride), count));
	}

	/**
	 * Goes through the counts of a range of days. Tiles hold more days than asked for, and may still have counts of days
	 * that are no longer kept.
	 */
	private static void forEach(Map<Integer, Tile> tiles, long from, long until, CountConsumer consumer) {
		for (Tile tile : tiles.values()) {
			for (int index = 0; index < tile.size(); index++) {
				if (tile.item(index) >= from && tile.item(index) < until) {
					consumer.accept(tile.item(index), tile.count(index));
				}
			}
		}
	}

	private Map<Split, Map<Integer, Tile>> readSplits(ActorScan scan, TileRange range, String dimension) {
		return tileStore.readSplits(scan.pins().build(), scan.pins().revision(), List.of(range), dimension).getFirst();
	}

	private List<Map<Integer, Tile>> read(ActorScan scan, List<TileRange> ranges) {
		return tileStore.read(scan.pins().build(), scan.pins().revision(), ranges);
	}
}
