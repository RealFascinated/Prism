package cc.fascinated.prism.analytics.clickhouse.write;

import java.util.Arrays;
import java.util.UUID;

/**
 * A growing byte buffer that writes ClickHouse's {@code RowBinary} encodings of the column types ingest uses: fixed-width
 * integers and floats little-endian, a {@code UUID} as two little-endian halves, and strings as a varint byte length
 * followed by UTF-8. Text is encoded straight into the buffer, so no per-value string or byte array is built.
 */
public final class RowBinaryBuffer {

	/** Bytes a varint length of any non-negative {@code int} can take. */
	private static final int MAX_VARINT_BYTES = 5;

	private byte[] bytes;
	private int length;

	/**
	 * Creates a buffer.
	 *
	 * @param initialCapacity the bytes to allocate up front
	 */
	public RowBinaryBuffer(int initialCapacity) {
		this.bytes = new byte[Math.max(initialCapacity, 64)];
	}

	/**
	 * Returns the buffer's storage, whose first {@link #length()} bytes are the written rows.
	 *
	 * @return the backing array, not a copy
	 */
	public byte[] bytes() {
		return bytes;
	}

	/**
	 * Returns how many bytes were written.
	 *
	 * @return the written length
	 */
	public int length() {
		return length;
	}

	/**
	 * Writes one byte.
	 *
	 * @param value the byte, of which only the low eight bits are used
	 */
	public void writeByte(int value) {
		ensure(1);
		bytes[length++] = (byte) value;
	}

	/**
	 * Writes an {@code UInt16}.
	 *
	 * @param value the value, in 0 to 65535
	 * @throws IllegalArgumentException when the value does not fit
	 */
	public void writeUInt16(int value) {
		if (value < 0 || value > 0xFFFF) {
			throw new IllegalArgumentException("Value does not fit UInt16: " + value);
		}
		ensure(2);
		bytes[length++] = (byte) value;
		bytes[length++] = (byte) (value >>> 8);
	}

	/**
	 * Writes an {@code Int64}, which is also how {@code DateTime64(3)} stores epoch milliseconds.
	 *
	 * @param value the value
	 */
	public void writeInt64(long value) {
		ensure(8);
		for (int shift = 0; shift < 64; shift += 8) {
			bytes[length++] = (byte) (value >>> shift);
		}
	}

	/**
	 * Writes a {@code Float64}.
	 *
	 * @param value the value
	 */
	public void writeFloat64(double value) {
		writeInt64(Double.doubleToRawLongBits(value));
	}

	/**
	 * Writes a {@code UUID}.
	 *
	 * @param value the value
	 */
	public void writeUuid(UUID value) {
		writeInt64(value.getMostSignificantBits());
		writeInt64(value.getLeastSignificantBits());
	}

	/**
	 * Writes bytes that were encoded earlier, such as a batch-wide value.
	 *
	 * @param source the bytes
	 */
	public void writeBytes(byte[] source) {
		ensure(source.length);
		System.arraycopy(source, 0, bytes, length, source.length);
		length += source.length;
	}

	/**
	 * Writes a {@code String}, replacing an unpaired surrogate with U+FFFD, which UTF-8 cannot carry.
	 *
	 * @param value the text
	 */
	public void writeString(CharSequence value) {
		int start = beginLengthPrefixed();
		writeUtf8(value);
		endLengthPrefixed(start);
	}

	/**
	 * Starts a value whose byte length is written before it but is only known once it is complete, such as a JSON text.
	 * Write the content, then call {@link #endLengthPrefixed}.
	 *
	 * @return the position to pass to {@link #endLengthPrefixed}
	 */
	public int beginLengthPrefixed() {
		ensure(MAX_VARINT_BYTES);
		length += MAX_VARINT_BYTES;
		return length;
	}

	/**
	 * Finishes a value started with {@link #beginLengthPrefixed} by writing its varint length in front of it.
	 *
	 * @param start the position {@link #beginLengthPrefixed} returned
	 */
	public void endLengthPrefixed(int start) {
		int contentLength = length - start;
		int prefixStart = start - MAX_VARINT_BYTES;
		int contentStart = prefixStart + varintLength(contentLength);
		if (contentStart != start) {
			System.arraycopy(bytes, start, bytes, contentStart, contentLength);
		}
		int position = prefixStart;
		int remaining = contentLength;
		while (remaining >= 0x80) {
			bytes[position++] = (byte) (remaining | 0x80);
			remaining >>>= 7;
		}
		bytes[position] = (byte) remaining;
		length = contentStart + contentLength;
	}

	/**
	 * Writes the characters as UTF-8 with no length prefix.
	 *
	 * @param value the text
	 */
	public void writeUtf8(CharSequence value) {
		writeUtf8(value, 0, value.length());
	}

	/**
	 * Writes part of a text as UTF-8 with no length prefix.
	 *
	 * @param value the text
	 * @param from  the first character to write
	 * @param to    the end of the range, exclusive
	 */
	public void writeUtf8(CharSequence value, int from, int to) {
		ensure((to - from) * 3);
		int position = length;
		byte[] target = bytes;
		for (int index = from; index < to; index++) {
			char character = value.charAt(index);
			if (character < 0x80) {
				target[position++] = (byte) character;
			} else if (character < 0x800) {
				target[position++] = (byte) (0xC0 | (character >> 6));
				target[position++] = (byte) (0x80 | (character & 0x3F));
			} else if (Character.isHighSurrogate(character) && index + 1 < to
				&& Character.isLowSurrogate(value.charAt(index + 1))) {
				int codePoint = Character.toCodePoint(character, value.charAt(++index));
				target[position++] = (byte) (0xF0 | (codePoint >> 18));
				target[position++] = (byte) (0x80 | ((codePoint >> 12) & 0x3F));
				target[position++] = (byte) (0x80 | ((codePoint >> 6) & 0x3F));
				target[position++] = (byte) (0x80 | (codePoint & 0x3F));
			} else {
				char encoded = Character.isSurrogate(character) ? '\uFFFD' : character;
				target[position++] = (byte) (0xE0 | (encoded >> 12));
				target[position++] = (byte) (0x80 | ((encoded >> 6) & 0x3F));
				target[position++] = (byte) (0x80 | (encoded & 0x3F));
			}
		}
		length = position;
	}

	/**
	 * Writes ASCII text that needs no escaping or encoding, such as a number.
	 *
	 * @param value the text, ASCII only
	 */
	public void writeAscii(String value) {
		int size = value.length();
		ensure(size);
		for (int index = 0; index < size; index++) {
			bytes[length++] = (byte) value.charAt(index);
		}
	}

	/**
	 * Writes a {@code long} as decimal ASCII.
	 *
	 * @param value the number
	 */
	public void writeDecimal(long value) {
		ensure(20);
		if (value == Long.MIN_VALUE) {
			writeAscii("-9223372036854775808");
			return;
		}
		if (value < 0) {
			bytes[length++] = '-';
			value = -value;
		}
		int digits = 1;
		for (long rest = value; rest >= 10; rest /= 10) {
			digits++;
		}
		int position = length + digits;
		do {
			bytes[--position] = (byte) ('0' + (value % 10));
			value /= 10;
		} while (value > 0);
		length += digits;
	}

	private static int varintLength(int value) {
		int size = 1;
		while (value >= 0x80) {
			value >>>= 7;
			size++;
		}
		return size;
	}

	private void ensure(int extra) {
		if (length + extra > bytes.length) {
			bytes = Arrays.copyOf(bytes, Math.max(bytes.length * 2, length + extra));
		}
	}
}
