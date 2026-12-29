package cc.fascinated.prism.analytics.actor.tile;

import java.util.Arrays;

/**
 * Numbers written with seven bits per byte, so small ones take one byte.
 */
public final class Varints {

	/** Bytes the longest number takes. */
	static final int MOST_BYTES = 10;

	/**
	 * @param values numbers that never fall
	 * @return the distance of each from the one before it
	 */
	public static byte[] encodeAscending(long[] values) {
		byte[] bytes = new byte[values.length * MOST_BYTES];
		int length = 0;
		long before = 0;
		for (long value : values) {
			length = write(bytes, length, value - before);
			before = value;
		}
		return Arrays.copyOf(bytes, length);
	}

	/**
	 * @param bytes what {@link #encodeAscending} returned
	 * @return the numbers
	 */
	public static long[] decodeAscending(byte[] bytes) {
		long[] values = new long[count(bytes)];
		int position = 0;
		long before = 0;
		for (int index = 0; index < values.length; index++) {
			before += read(bytes, position);
			position += length(bytes, position);
			values[index] = before;
		}
		return values;
	}

	static int write(byte[] bytes, int position, long value) {
		int next = position;
		long rest = value;
		while ((rest & ~0x7FL) != 0) {
			bytes[next++] = (byte) (rest | 0x80);
			rest >>>= 7;
		}
		bytes[next++] = (byte) rest;
		return next;
	}

	static int count(byte[] bytes) {
		int numbers = 0;
		for (byte value : bytes) {
			numbers += value >= 0 ? 1 : 0;
		}
		return numbers;
	}

	static long read(byte[] bytes, int start) {
		long value = 0;
		int shift = 0;
		int position = start;
		byte read;
		do {
			read = bytes[position++];
			value |= (read & 0x7FL) << shift;
			shift += 7;
		} while (read < 0);
		return value;
	}

	static int length(byte[] bytes, int start) {
		int position = start;
		while (bytes[position++] < 0) {
			continue;
		}
		return position - start;
	}
}
