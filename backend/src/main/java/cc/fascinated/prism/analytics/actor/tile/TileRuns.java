package cc.fascinated.prism.analytics.actor.tile;

import cc.fascinated.prism.analytics.actor.tile.TileChanges.SeriesKey;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.BiConsumer;

/**
 * Collects the counts of a whole replay, which can be more than fit in memory. What is too much is written to a temporary
 * file in the order of the tiles, and everything about a tile is added up when the replay is over. Storing the counts
 * bit by bit instead would write every tile again each time.
 */
public final class TileRuns implements AutoCloseable {

	private static final TileFamily[] FAMILIES = TileFamily.values();
	private static final int WRITE_BUFFER_BYTES = 256 * 1024;
	private static final int READ_BUFFER_BYTES = 16 * 1024;

	private final long mostChanges;
	private final List<Long> runEnds = new ArrayList<>();
	private TileChanges counted = new TileChanges();
	private FileChannel file;

	/**
	 * @param mostChanges how many changes to hold in memory, about 16 bytes each
	 */
	public TileRuns(long mostChanges) {
		this.mostChanges = mostChanges;
	}

	/**
	 * @param changes further counts, not used any more afterwards
	 */
	public synchronized void add(TileChanges changes) {
		counted.add(changes);
		if (counted.size() >= mostChanges) {
			writeRun();
		}
	}

	/**
	 * Adds everything up. Nothing can be added afterwards.
	 *
	 * @param consumer takes each tile once
	 */
	synchronized void forEach(BiConsumer<TileKey, Tile> consumer) {
		if (runEnds.isEmpty()) {
			counted.forEach((series, slots) -> slots.forEach((slot, buffer) ->
				consumer.accept(new TileKey(series, slot), buffer.toTile())));
			return;
		}
		writeRun();
		PriorityQueue<Run> runs = new PriorityQueue<>((first, second) -> first.key.compareTo(second.key));
		long start = 0;
		for (long end : runEnds) {
			Run run = new Run(file, start, end);
			if (run.next()) {
				runs.add(run);
			}
			start = end;
		}
		while (!runs.isEmpty()) {
			TileKey key = runs.peek().key;
			TileBuffer sum = new TileBuffer();
			while (!runs.isEmpty() && runs.peek().key.equals(key)) {
				Run run = runs.remove();
				sum.add(run.tile);
				if (run.next()) {
					runs.add(run);
				}
			}
			consumer.accept(key, sum.toTile());
		}
	}

	private void writeRun() {
		List<Map.Entry<TileKey, TileBuffer>> tiles = new ArrayList<>();
		counted.forEach((series, slots) -> slots.forEach((slot, buffer) ->
			tiles.add(Map.entry(new TileKey(series, slot), buffer))));
		tiles.sort(Map.Entry.comparingByKey());
		counted = new TileChanges();
		try {
			if (file == null) {
				file = FileChannel.open(Files.createTempFile("prism-tiles-", null), StandardOpenOption.READ,
					StandardOpenOption.WRITE, StandardOpenOption.DELETE_ON_CLOSE);
			}
			DataOutputStream output = new DataOutputStream(
				new BufferedOutputStream(Channels.newOutputStream(file), WRITE_BUFFER_BYTES));
			for (Map.Entry<TileKey, TileBuffer> tile : tiles) {
				write(output, tile.getKey(), tile.getValue().toTile().encode());
			}
			output.flush();
			runEnds.add(file.position());
		} catch (IOException exception) {
			throw new UncheckedIOException("Counts could not be written to a temporary file", exception);
		}
	}

	private static void write(DataOutputStream output, TileKey key, byte[] items) throws IOException {
		SeriesKey series = key.series();
		output.writeByte(series.family().ordinal());
		output.writeByte(series.scope());
		output.writeUTF(series.partitionKey());
		output.writeInt(series.selection());
		byte[] split = series.split().encode();
		output.writeInt(split.length);
		output.write(split);
		output.writeInt(key.slot());
		output.writeInt(items.length);
		output.write(items);
	}

	/** Lets go of the temporary file. */
	@Override
	public synchronized void close() {
		try {
			if (file != null) {
				file.close();
			}
		} catch (IOException exception) {
			throw new UncheckedIOException("The temporary file of counts could not be closed", exception);
		}
	}

	/** The tiles written at one time, read one by one. */
	private static final class Run {

		private final DataInputStream input;
		private TileKey key;
		private Tile tile;

		private Run(FileChannel file, long start, long end) {
			this.input = new DataInputStream(new BufferedInputStream(new Section(file, start, end), READ_BUFFER_BYTES));
		}

		private boolean next() {
			try {
				int family = input.read();
				if (family < 0) {
					return false;
				}
				int scope = input.readByte();
				String partitionKey = input.readUTF();
				int selection = input.readInt();
				byte[] split = input.readNBytes(input.readInt());
				key = new TileKey(new SeriesKey(FAMILIES[family], scope, partitionKey, selection,
					split.length == 0 ? Split.NONE : Split.decode(split)), input.readInt());
				tile = Tile.decode(input.readNBytes(input.readInt()));
				return true;
			} catch (IOException exception) {
				throw new UncheckedIOException("Counts could not be read from their temporary file", exception);
			}
		}
	}

	/** A part of the file, so that all runs can be read at the same time. */
	private static final class Section extends InputStream {

		private final FileChannel file;
		private final long end;
		private long position;

		private Section(FileChannel file, long start, long end) {
			this.file = file;
			this.position = start;
			this.end = end;
		}

		@Override
		public int read() throws IOException {
			byte[] single = new byte[1];
			return read(single, 0, 1) < 0 ? -1 : single[0] & 0xFF;
		}

		@Override
		public int read(byte[] target, int offset, int length) throws IOException {
			if (position >= end) {
				return -1;
			}
			int count = file.read(ByteBuffer.wrap(target, offset, (int) Math.min(length, end - position)), position);
			position += Math.max(count, 0);
			return count;
		}
	}
}
