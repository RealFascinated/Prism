package cc.fascinated.prism.analytics.actor.tile;

import cc.fascinated.prism.analytics.actor.document.PlaceKey;
import cc.fascinated.prism.analytics.actor.tile.TileChanges.SeriesKey;
import cc.fascinated.prism.common.persistence.SqlArrays;
import cc.fascinated.prism.common.time.UtcDays;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Stores the counts of {@code actor_tiles}. A changed tile is added under the revision that changes it and the older one
 * stays until nobody can read it any more.
 */
@Repository
public class TileStore {

	private static final String OF_SERIES = "build = ? AND family = wanted.family AND scope = wanted.scope "
		+ "AND partition_key = wanted.partition_key COLLATE \"C\" AND selection = wanted.selection ";
	private static final String VERSION = "AND slot BETWEEN wanted.first_slot AND wanted.last_slot AND revision <= ? ";
	private static final String NEWEST = "SELECT wanted.position, tile.value FROM unnest(?::smallint[], ?::smallint[], "
		+ "?::text[], ?::smallint[], ?::bytea[], ?::integer[]) WITH ORDINALITY AS wanted(family, scope, partition_key, "
		+ "selection, split, slot, position) CROSS JOIN LATERAL (SELECT %s AS value FROM actor_tiles WHERE " + OF_SERIES
		+ "AND split = wanted.split AND slot = wanted.slot ORDER BY revision DESC LIMIT 1) AS tile";
	private static final String INSERT = "INSERT INTO actor_tiles (family, scope, partition_key, selection, split, slot, "
		+ "items, build, revision) SELECT added.*, ?, ? FROM unnest(?::smallint[], ?::smallint[], ?::text[], ?::smallint[], "
		+ "?::bytea[], ?::integer[], ?::bytea[]) AS added "
		+ "ON CONFLICT (build, family, scope, partition_key, selection, split, slot, revision) DO UPDATE SET items = excluded.items";
	private static final String WANTED_RANGES = "FROM unnest(?::smallint[], ?::smallint[], ?::text[], ?::smallint[], "
		+ "?::integer[], ?::integer[]) WITH ORDINALITY AS wanted(family, scope, partition_key, selection, first_slot, last_slot, "
		+ "position) CROSS JOIN LATERAL ";
	private static final String RANGES = "SELECT wanted.position, tile.slot, tile.items " + WANTED_RANGES
		+ "(SELECT DISTINCT ON (slot) slot, items "
		+ "FROM actor_tiles WHERE " + OF_SERIES + "AND split = '' " + VERSION
		+ "ORDER BY slot DESC, revision DESC) AS tile";
	private static final String SPLITS = "SELECT wanted.position, tile.split, tile.slot, tile.items " + WANTED_RANGES
		+ "(SELECT DISTINCT ON (split, slot) split, "
		+ "slot, items FROM actor_tiles WHERE " + OF_SERIES + "AND split >= ? AND split < ? " + VERSION
		+ "ORDER BY split DESC, slot DESC, revision DESC) AS tile";
	private static final String OF_PARTITIONS = "SELECT wanted.position, tile.partition_key, tile.slot, tile.items "
		+ "FROM unnest(?::smallint[], ?::integer[], ?::integer[]) WITH ORDINALITY AS wanted(family, first_slot, last_slot, "
		+ "position) CROSS JOIN LATERAL (SELECT DISTINCT ON (partition_key, slot) partition_key, slot, items "
		+ "FROM actor_tiles WHERE build = ? AND family = wanted.family AND scope = 2 AND selection = 0 "
		+ "AND split = '' " + VERSION
		+ "ORDER BY partition_key DESC, slot DESC, revision DESC) AS tile";
	private static final int TILES_PER_STATEMENT = 5000;
	private static final int MOST_ITEMS_AT_ONCE = 500_000; // 16 bytes each
	private static final long MOST_STORED_BYTES_AT_ONCE = 4 * 1024 * 1024; // up to eight times as much in memory
	/** How many days a reader of an older revision can be behind the oldest kept day. */
	private static final int DAYS_STILL_READ = 2;

	private final JdbcTemplate jdbcTemplate;

	public TileStore(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/**
	 * A stretch of one series.
	 *
	 * @param family       what is counted
	 * @param scope        {@link PlaceKey#ACTOR} or {@link PlaceKey#PARTITION}
	 * @param partitionKey the partition, empty for the whole project
	 * @param selection    which sessions or days
	 * @param firstSlot    the first slot
	 * @param lastSlot     the last slot
	 */
	public record TileRange(TileFamily family, int scope, String partitionKey, int selection, int firstSlot, int lastSlot) {

		/**
		 * @param family       what is counted
		 * @param partitionKey the partition, null for the whole project
		 * @param selection    which sessions or days
		 * @param firstDay     the first day, in days since the epoch
		 * @param lastDay      the last day
		 * @return the slots those days are in
		 */
		public static TileRange ofDays(TileFamily family, String partitionKey, int selection, long firstDay, long lastDay) {
			return ofSlots(family, partitionKey, selection, family.firstSlotOf(firstDay), family.lastSlotOf(lastDay));
		}

		/**
		 * Names the steps of hours that follow each other.
		 *
		 * @param partitionKey the partition, or {@code null} for all of them together
		 * @param selection    the stream
		 * @param firstHour    the first hour since 1970
		 * @param lastHour     the last one
		 */
		public static TileRange ofHours(String partitionKey, int selection, long firstHour, long lastHour) {
			return ofSlots(TileFamily.STEPS, partitionKey, selection, (int) firstHour, (int) lastHour);
		}

		private static TileRange ofSlots(TileFamily family, String partitionKey, int selection, int firstSlot, int lastSlot) {
			return partitionKey == null ? new TileRange(family, PlaceKey.ACTOR, "", selection, firstSlot, lastSlot)
				: new TileRange(family, PlaceKey.PARTITION, partitionKey, selection, firstSlot, lastSlot);
		}
	}

	/**
	 * @param build    the replay everything of the kind comes from
	 * @param revision the published revision to read
	 * @param ranges   the wanted tiles
	 * @return per range its tiles by slot
	 */
	public List<Map<Integer, Tile>> read(long build, long revision, List<TileRange> ranges) {
		List<Map<Integer, Tile>> tiles = emptyRanges(ranges.size());
		jdbcTemplate.query(RANGES, (statement) -> {
			setRanges(statement, ranges);
			statement.setLong(7, build);
			statement.setLong(8, revision);
		}, (row) -> {
			tiles.get(row.getInt(1) - 1).put(row.getInt(2), Tile.decode(row.getBytes(3)));
		});
		return tiles;
	}

	/**
	 * Reads counts by where the actors came from.
	 *
	 * @param build     the replay everything of the kind comes from
	 * @param revision  the published revision to read
	 * @param ranges    the wanted tiles, of families that are counted so
	 * @param dimension the acquisition dimension
	 * @return per range the tiles of each split by slot
	 */
	public List<Map<Split, Map<Integer, Tile>>> readSplits(long build, long revision, List<TileRange> ranges, String dimension) {
		List<Map<Split, Map<Integer, Tile>>> splits =
			Stream.<Map<Split, Map<Integer, Tile>>>generate(HashMap::new).limit(ranges.size()).toList();
		jdbcTemplate.query(SPLITS, (statement) -> {
			setRanges(statement, ranges);
			statement.setLong(7, build);
			statement.setBytes(8, Split.firstOf(dimension));
			statement.setBytes(9, Split.endOf(dimension));
			statement.setLong(10, revision);
		}, (row) -> {
			splits.get(row.getInt(1) - 1).computeIfAbsent(Split.decode(row.getBytes(2)), (split) -> new HashMap<>())
				.put(row.getInt(3), Tile.decode(row.getBytes(4)));
		});
		return splits;
	}

	private static void setRanges(PreparedStatement statement, List<TileRange> ranges) throws SQLException {
		statement.setArray(1, SqlArrays.of(statement, "smallint", ranges, (range) -> range.family.code()));
		statement.setArray(2, SqlArrays.of(statement, "smallint", ranges, TileRange::scope));
		statement.setArray(3, SqlArrays.of(statement, "text", ranges, TileRange::partitionKey));
		statement.setArray(4, SqlArrays.of(statement, "smallint", ranges, TileRange::selection));
		statement.setArray(5, SqlArrays.of(statement, "integer", ranges, TileRange::firstSlot));
		statement.setArray(6, SqlArrays.of(statement, "integer", ranges, TileRange::lastSlot));
	}

	/**
	 * Reads the tiles over all sessions of every partition.
	 *
	 * @param build    the replay everything of the kind comes from
	 * @param revision the published revision to read
	 * @param ranges   the wanted families and slots; the place they name is ignored
	 * @return by partition the tiles of each range by slot, in the order of the ranges
	 */
	public Map<String, List<Map<Integer, Tile>>> readPartitions(long build, long revision, List<TileRange> ranges) {
		Map<String, List<Map<Integer, Tile>>> partitions = new HashMap<>();
		jdbcTemplate.query(OF_PARTITIONS, (statement) -> {
			statement.setArray(1, SqlArrays.of(statement, "smallint", ranges, (range) -> range.family.code()));
			statement.setArray(2, SqlArrays.of(statement, "integer", ranges, TileRange::firstSlot));
			statement.setArray(3, SqlArrays.of(statement, "integer", ranges, TileRange::lastSlot));
			statement.setLong(4, build);
			statement.setLong(5, revision);
		}, (row) -> {
			partitions.computeIfAbsent(row.getString(2), (partition) -> emptyRanges(ranges.size())).get(row.getInt(1) - 1)
				.put(row.getInt(3), Tile.decode(row.getBytes(4)));
		});
		return partitions;
	}

	private static List<Map<Integer, Tile>> emptyRanges(int count) {
		return Stream.<Map<Integer, Tile>>generate(HashMap::new).limit(count).toList();
	}

	/**
	 * Adds changes to the newest tiles, within the transaction that publishes them.
	 *
	 * @param build    the replay everything of the kind comes from
	 * @param revision the revision that publishes them; tiles already stored under it are replaced
	 * @param changes  what to add
	 * @param floorDay the oldest day that is kept
	 */
	public void apply(long build, long revision, TileChanges changes, int floorDay) {
		Additions additions = new Additions(build, revision, floorDay);
		changes.forEach((series, slots) -> slots.forEach((slot, buffer) ->
			additions.add(new TileKey(series, slot), buffer.toTile())));
		additions.write();
	}

	/**
	 * Stores everything a replay counted, in a build that nobody reads yet.
	 *
	 * @param build         the build
	 * @param runs          the counts
	 * @param floorDay      the oldest day that is kept
	 * @param requireWanted called again and again, and ends the work by throwing
	 */
	public void store(long build, TileRuns runs, int floorDay, Runnable requireWanted) {
		Additions additions = new Additions(build, 0, floorDay);
		runs.forEach((key, tile) -> {
			requireWanted.run();
			additions.add(key, tile);
		});
		additions.write();
	}

	/** Collects additions and stores them in portions, so that neither they nor what is stored has to fit in memory. */
	private final class Additions {

		private final long build;
		private final long revision;
		private final int floorDay;
		private Map<TileKey, Tile> waiting = new LinkedHashMap<>();
		private long items;

		private Additions(long build, long revision, int floorDay) {
			this.build = build;
			this.revision = revision;
			this.floorDay = floorDay;
		}

		private void add(TileKey key, Tile tile) {
			if (tile.size() == 0) {
				return;
			}
			waiting.put(key, tile);
			items += tile.size();
			if (items >= MOST_ITEMS_AT_ONCE || waiting.size() >= TILES_PER_STATEMENT) {
				write();
			}
		}

		private void write() {
			if (waiting.isEmpty()) {
				return;
			}
			long[] storedBytes = storedBytes(build, List.copyOf(waiting.keySet()));
			Map<TileKey, Tile> portion = new LinkedHashMap<>();
			long bytes = 0;
			int position = 0;
			for (Map.Entry<TileKey, Tile> tile : waiting.entrySet()) {
				if (!portion.isEmpty() && bytes + storedBytes[position] > MOST_STORED_BYTES_AT_ONCE) {
					addToNewest(build, revision, portion, floorDay);
					portion = new LinkedHashMap<>();
					bytes = 0;
				}
				portion.put(tile.getKey(), tile.getValue());
				bytes += storedBytes[position++];
			}
			addToNewest(build, revision, portion, floorDay);
			waiting = new LinkedHashMap<>();
			items = 0;
		}
	}

	private long[] storedBytes(long build, List<TileKey> keys) {
		long[] bytes = new long[keys.size()];
		jdbcTemplate.query(NEWEST.formatted("octet_length(items)"), (statement) -> {
			setKeys(statement, 1, keys);
			statement.setLong(7, build);
		}, (row) -> {
			bytes[row.getInt(1) - 1] = row.getLong(2);
		});
		return bytes;
	}

	private void addToNewest(long build, long revision, Map<TileKey, Tile> added, int floorDay) {
		Map<TileKey, List<Integer>> hoursOfDays = new LinkedHashMap<>();
		added.keySet().stream().filter((key) -> key.series().family() == TileFamily.STEPS).forEach((key) ->
			hoursOfDays.computeIfAbsent(new TileKey(seriesOf(TileFamily.PEAKS, key.series()), key.slot() / UtcDays.DAY_HOURS),
				(day) -> new ArrayList<>()).add(key.slot()));
		List<TileKey> needed = new ArrayList<>(added.keySet());
		needed.addAll(hoursOfDays.keySet());
		hoursOfDays.keySet().stream().map((day) -> new TileKey(seriesOf(TileFamily.HIGHEST, day.series()), 0)).distinct()
			.filter((key) -> hasHighest(key.series())).forEach(needed::add);
		Map<TileKey, Tile> stored = readNewest(build, needed);
		Map<TileKey, Tile> next = new LinkedHashMap<>();
		added.forEach((key, tile) -> next.put(key, stored.getOrDefault(key, Tile.EMPTY).plus(tile)));
		hoursOfDays.forEach((day, hours) -> {
			Tile peaks = stored.getOrDefault(day, Tile.EMPTY);
			for (int hour : hours) {
				peaks = withHour(peaks, hour, next.get(new TileKey(seriesOf(TileFamily.STEPS, day.series()), hour)));
			}
			next.put(day, peaks);
			TileKey highest = new TileKey(seriesOf(TileFamily.HIGHEST, day.series()), 0);
			if (hasHighest(day.series())) {
				Tile kept = next.containsKey(highest) ? next.get(highest)
					: stored.getOrDefault(highest, Tile.EMPTY).replacing(0, floorDay, Tile.EMPTY);
				next.put(highest, kept.replacing(day.slot(), day.slot() + 1L, single(day.slot(), highestOf(peaks, day.slot()))));
			}
		});
		next.entrySet().removeIf((tile) -> tile.getValue().size() == 0 && !stored.containsKey(tile.getKey()));
		insert(build, revision, next);
	}

	private static SeriesKey seriesOf(TileFamily family, SeriesKey series) {
		return new SeriesKey(family, series.scope(), series.partitionKey(), series.selection(), Split.NONE);
	}

	private static boolean hasHighest(SeriesKey series) {
		return series.scope() == PlaceKey.PARTITION && series.selection() == TileFamily.EVERYTHING;
	}

	private static Tile single(long item, long count) {
		return count == 0 ? Tile.EMPTY : new Tile(new long[] {item}, new long[] {count}, 1);
	}

	private static Tile withHour(Tile peaks, int hour, Tile steps) {
		long level = 0;
		long atStart = 0;
		long peak = 0;
		long peakOffset = 0;
		int first = 0;
		if (steps.size() > 0 && steps.item(0) == 0) {
			level = steps.count(0);
			atStart = level;
			peak = level;
			first = 1;
		}
		for (int index = first; index < steps.size(); index++) {
			level += steps.count(index);
			if (level > peak) {
				peak = level;
				peakOffset = steps.item(index);
			}
		}
		TileBuffer values = new TileBuffer();
		long item = (long) hour * TileFamily.PEAKS_STRIDE;
		values.add(item + TileFamily.NET, level);
		values.add(item + TileFamily.NET_AT_START, atStart);
		values.add(item + TileFamily.PEAK, peak);
		values.add(item + TileFamily.PEAK_OFFSET, peakOffset);
		return peaks.replacing(item, item + TileFamily.PEAKS_STRIDE, values.toTile());
	}

	private static long highestOf(Tile peaks, int day) {
		long level = 0;
		long highest = Long.MIN_VALUE;
		for (long hour = (long) day * UtcDays.DAY_HOURS; hour < (day + 1L) * UtcDays.DAY_HOURS; hour++) {
			highest = Math.max(highest, level + peaks.countOf(hour * TileFamily.PEAKS_STRIDE + TileFamily.PEAK));
			level += peaks.countOf(hour * TileFamily.PEAKS_STRIDE + TileFamily.NET);
		}
		return highest;
	}

	private Map<TileKey, Tile> readNewest(long build, List<TileKey> keys) {
		Map<TileKey, Tile> tiles = HashMap.newHashMap(keys.size());
		for (int start = 0; start < keys.size(); start += TILES_PER_STATEMENT) {
			List<TileKey> wanted = keys.subList(start, Math.min(keys.size(), start + TILES_PER_STATEMENT));
			jdbcTemplate.query(NEWEST.formatted("items"), (statement) -> {
				setKeys(statement, 1, wanted);
				statement.setLong(7, build);
			}, (row) -> {
				tiles.put(wanted.get(row.getInt(1) - 1), Tile.decode(row.getBytes(2)));
			});
		}
		return tiles;
	}

	private void insert(long build, long revision, Map<TileKey, Tile> tiles) {
		List<Map.Entry<TileKey, Tile>> entries = List.copyOf(tiles.entrySet());
		for (int start = 0; start < entries.size(); start += TILES_PER_STATEMENT) {
			List<Map.Entry<TileKey, Tile>> added = entries.subList(start,
				Math.min(entries.size(), start + TILES_PER_STATEMENT));
			jdbcTemplate.update(INSERT, (statement) -> {
				statement.setLong(1, build);
				statement.setLong(2, revision);
				setKeys(statement, 3, added.stream().map(Map.Entry::getKey).toList());
				statement.setArray(9, SqlArrays.of(statement, "bytea", added, (tile) -> tile.getValue().encode()));
			});
		}
	}

	private static void setKeys(PreparedStatement statement, int position, List<TileKey> keys) throws SQLException {
		statement.setArray(position, SqlArrays.of(statement, "smallint", keys, (key) -> key.series().family().code()));
		statement.setArray(position + 1, SqlArrays.of(statement, "smallint", keys, (key) -> key.series().scope()));
		statement.setArray(position + 2, SqlArrays.of(statement, "text", keys, (key) -> key.series().partitionKey()));
		statement.setArray(position + 3, SqlArrays.of(statement, "smallint", keys, (key) -> key.series().selection()));
		statement.setArray(position + 4, SqlArrays.of(statement, "bytea", keys, (key) -> key.series().split().encode()));
		statement.setArray(position + 5, SqlArrays.of(statement, "integer", keys, (key) -> key.slot()));
	}

	/**
	 * Deletes tiles that a newer one replaced for every reader, the ones that count nothing any more, and the ones about
	 * nothing but days that are no longer kept.
	 *
	 * @param build        the replay everything of the kind comes from
	 * @param readableFrom the oldest revision that can still be read
	 * @param floorDay     the oldest day that is kept
	 */
	public void deleteReplaced(long build, long readableFrom, int floorDay) {
		jdbcTemplate.update("""
			DELETE FROM actor_tiles WHERE build = ? AND ctid = ANY(ARRAY(
				SELECT stored FROM (SELECT ctid AS stored, revision, items, lead(revision) OVER (PARTITION BY family,
					scope, partition_key, selection, split, slot ORDER BY revision) AS replaced_by
					FROM actor_tiles WHERE build = ?) AS versions
				WHERE replaced_by <= ? OR (replaced_by IS NULL AND items = '' AND revision <= ?)))""",
			build, build, readableFrom, readableFrom);
		List<TileFamily> ageing = Arrays.stream(TileFamily.values()).filter(TileFamily::isLimitedToKeptDays).toList();
		jdbcTemplate.update("DELETE FROM actor_tiles USING unnest(?::smallint[], ?::integer[]) AS kept(family, first_slot) "
			+ "WHERE build = ? AND actor_tiles.family = kept.family AND first_slot > CASE actor_tiles.family WHEN "
			+ TileFamily.LENGTHS.code() + " THEN slot % " + TileFamily.GAP_STRIDE + " ELSE slot END", (statement) -> {
				statement.setArray(1, SqlArrays.of(statement, "smallint", ageing, TileFamily::code));
				statement.setArray(2, SqlArrays.of(statement, "integer", ageing,
					(family) -> family.firstSlotOf(floorDay - DAYS_STILL_READ)));
				statement.setLong(3, build);
			});
	}

	/**
	 * @return every build tiles are stored of
	 */
	public List<Long> builds() {
		return jdbcTemplate.queryForList("SELECT DISTINCT build FROM actor_tiles", Long.class);
	}

	/**
	 * @param build a build nothing is read from any more
	 */
	public void deleteBuild(long build) {
		jdbcTemplate.update("DELETE FROM actor_tiles WHERE build = ?", build);
	}
}
