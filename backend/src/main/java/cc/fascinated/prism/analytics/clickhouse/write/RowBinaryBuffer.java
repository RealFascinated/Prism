package cc.fascinated.prism.analytics.clickhouse.write;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.UUID;

/**
 * A growing byte buffer that writes ClickHouse's {@code RowBinary} encodings of the column types ingest uses: fixed-width
 * integers and floats little-endian, a {@code UUID} as two little-endian halves, and strings as a varint byte length
 * followed by UTF-8. Text is encoded straight into the buffer, so no per-value string or byte array is built.
 */
public final class RowBinaryBuffer {

	private static final VarHandle INT32 = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
	private static final VarHandle INT64 = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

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
	 * Writes four bytes, little-endian, which holds both a signed and an unsigned 32-bit number.
	 *
	 * @param value the bits to write
	 */
	public void writeInt32(int value) {
		ensure(Integer.BYTES);
		INT32.set(bytes, length, value);
		length += Integer.BYTES;
	}

	/**
	 * Writes the number of elements an array starts with.
	 *
	 * @param size the number of elements
	 */
	public void writeArraySize(int size) {
		ensure(MAX_VARINT_BYTES);
		int remaining = size;
		while (remaining >= 0x80) {
			bytes[length++] = (byte) (remaining | 0x80);
			remaining >>>= 7;
		}
		bytes[length++] = (byte) remaining;
	}

	/**
	 * Writes an {@code Int64}, which is also how {@code DateTime64(3)} stores epoch milliseconds.
	 *
	 * @param value the value
	 */
	public void writeInt64(long value) {
		ensure(Long.BYTES);
		INT64.set(bytes, length, value);
		length += Long.BYTES;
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
	 * Writes a {@code String}, replacing an unpaired surrogate with U+FFFD, which UTF-8 cannot carry.
	 *
	 * @param value the text
	 */
	public void writeString(String value) {
		int characters = value.length();
		int encodedLength = encodedLength(value);
		writeArraySize(encodedLength);
		ensure(encodedLength);
		int position = length;
		byte[] target = bytes;
		for (int index = 0; index < characters; index++) {
			char character = value.charAt(index);
			if (character < 0x80) {
				target[position++] = (byte) character;
			} else if (character < 0x800) {
				target[position++] = (byte) (0xC0 | (character >> 6));
				target[position++] = (byte) (0x80 | (character & 0x3F));
			} else if (startsPair(value, index)) {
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

	private static int encodedLength(String value) {
		int characters = value.length();
		int size = characters;
		for (int index = 0; index < characters; index++) {
			char character = value.charAt(index);
			if (character >= 0x80) {
				if (character < 0x800) {
					size++;
				} else {
					size += 2;
					if (startsPair(value, index)) {
						index++;
					}
				}
			}
		}
		return size;
	}

	private static boolean startsPair(String value, int index) {
		return Character.isHighSurrogate(value.charAt(index)) && index + 1 < value.length()
			&& Character.isLowSurrogate(value.charAt(index + 1));
	}

	private void ensure(int extra) {
		if (length + extra > bytes.length) {
			bytes = Arrays.copyOf(bytes, Math.max(bytes.length * 2, length + extra));
		}
	}
}
