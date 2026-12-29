package cc.fascinated.prism.analytics.clickhouse.read;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

/**
 * Reads the values of a ClickHouse answer in the {@code RowBinary} format in the order the query selects them, for reads
 * of millions of rows where a map per row would cost more than the query itself.
 */
public final class RowBinaryReader {

	private static final int BUFFER_BYTES = 256 * 1024;
	private static final int SHARED_TEXTS = 4096;
	private static final int LONGEST_SHARED = 64;
	private static final long HASH_FACTOR = 0x9E3779B97F4A7C15L;
	private static final VarHandle INT = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
	private static final VarHandle LONG = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

	private final InputStream input;
	private final byte[][] sharedBytes = new byte[SHARED_TEXTS][];
	private final String[] shared = new String[SHARED_TEXTS];
	private byte[] buffer = new byte[BUFFER_BYTES];
	private int position;
	private int limit;

	/**
	 * @param input the body of the answer; the caller closes it
	 */
	public RowBinaryReader(InputStream input) {
		this.input = input;
	}

	/**
	 * @return whether another row follows
	 */
	public boolean hasNext() {
		return position < limit || fill(1);
	}

	/**
	 * @return the next {@code Int8}, {@code UInt8} or {@code Enum8}
	 */
	public int readByte() {
		need(1);
		return buffer[position++];
	}

	/**
	 * @return the next {@code Int32} or {@code UInt32}
	 */
	public int readInt32() {
		need(Integer.BYTES);
		int value = (int) INT.get(buffer, position);
		position += Integer.BYTES;
		return value;
	}

	/**
	 * @return the next {@code Int64} or {@code UInt64}
	 */
	public long readInt64() {
		need(Long.BYTES);
		long value = (long) LONG.get(buffer, position);
		position += Long.BYTES;
		return value;
	}

	/**
	 * @return the number of elements of the array or map that follows
	 */
	public int readSize() {
		int value = 0;
		int shift = 0;
		int read;
		do {
			read = readByte();
			value |= (read & 0x7F) << shift;
			shift += 7;
		} while (read < 0);
		return value;
	}

	/**
	 * @return the next {@code String}
	 */
	public String readString() {
		int length = readSize();
		need(length);
		String value = new String(buffer, position, length, StandardCharsets.UTF_8);
		position += length;
		return value;
	}

	/**
	 * Reads a string that is likely to come again, such as an event name, without creating it anew each time.
	 *
	 * @return the next {@code String}
	 */
	public String readSharedString() {
		int length = readSize();
		if (length == 0) {
			return "";
		}
		need(length);
		int start = position;
		position += length;
		if (length > LONGEST_SHARED) {
			return new String(buffer, start, length, StandardCharsets.UTF_8);
		}
		int slot = slotOf(start, length);
		byte[] known = sharedBytes[slot];
		if (known == null || !Arrays.equals(known, 0, known.length, buffer, start, start + length)) {
			sharedBytes[slot] = Arrays.copyOfRange(buffer, start, start + length);
			shared[slot] = new String(buffer, start, length, StandardCharsets.UTF_8);
		}
		return shared[slot];
	}

	private int slotOf(int start, int length) {
		long hash = length;
		int index = start;
		for (; index <= start + length - Long.BYTES; index += Long.BYTES) {
			hash = (hash ^ (long) LONG.get(buffer, index)) * HASH_FACTOR;
			hash ^= hash >>> 32;
		}
		for (; index < start + length; index++) {
			hash = (hash ^ buffer[index]) * HASH_FACTOR;
		}
		return (int) (hash >>> 40) & SHARED_TEXTS - 1;
	}

	/**
	 * @return the next {@code UUID}
	 */
	public UUID readUuid() {
		long mostSignificant = readInt64();
		return new UUID(mostSignificant, readInt64());
	}

	/**
	 * @return the next {@code Array(Int32)} or {@code Array(UInt32)}
	 */
	public int[] readInt32Array() {
		int[] values = new int[readSize()];
		for (int index = 0; index < values.length; index++) {
			values[index] = readInt32();
		}
		return values;
	}

	/**
	 * @return the next {@code Array(Int64)} or {@code Array(UInt64)}
	 */
	public long[] readInt64Array() {
		long[] values = new long[readSize()];
		for (int index = 0; index < values.length; index++) {
			values[index] = readInt64();
		}
		return values;
	}

	/**
	 * @return the next {@code Array(Int8)}, {@code Array(UInt8)} or {@code Array(Enum8)}
	 */
	public byte[] readByteArray() {
		int length = readSize();
		need(length);
		position += length;
		return Arrays.copyOfRange(buffer, position - length, position);
	}

	/**
	 * @return the next {@code Array(String)}
	 */
	public String[] readStringArray() {
		String[] values = new String[readSize()];
		for (int index = 0; index < values.length; index++) {
			values[index] = readSharedString();
		}
		return values;
	}

	private void need(int bytes) {
		if (limit - position < bytes && !fill(bytes)) {
			throw new UncheckedIOException(new EOFException("The answer ends in the middle of a row"));
		}
	}

	private boolean fill(int bytes) {
		int kept = limit - position;
		byte[] target = bytes > buffer.length ? new byte[Math.max(bytes, buffer.length * 2)] : buffer;
		System.arraycopy(buffer, position, target, 0, kept);
		buffer = target;
		position = 0;
		limit = kept;
		try {
			while (limit < bytes) {
				int read = input.read(buffer, limit, buffer.length - limit);
				if (read < 0) {
					return false;
				}
				limit += read;
			}
			return true;
		} catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
	}
}
