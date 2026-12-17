package cc.fascinated.prism.client;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Generates UUIDv7 values (RFC 9562): a millisecond timestamp, then random bits. Values made by one process sort in
 * creation order, even within the same millisecond.
 */
public final class UuidV7 {

	private static final int SEQUENCE_MASK = 0xFFF;
	private static final int SEQUENCE_START_LIMIT = SEQUENCE_MASK >>> 1;
	private static long lastMillis;
	private static int sequence;

	/**
	 * Returns a new UUIDv7. Safe to call from any thread.
	 *
	 * @return the identifier
	 */
	public static synchronized UUID generate() {
		long millis = System.currentTimeMillis();
		if (millis > lastMillis) {
			lastMillis = millis;
			// Starting in the lower half leaves room to count up within the millisecond without overflowing.
			sequence = ThreadLocalRandom.current().nextInt(SEQUENCE_START_LIMIT + 1);
		} else {
			sequence = (sequence + 1) & SEQUENCE_MASK;
			if (sequence == 0) {
				lastMillis++;
			}
			millis = lastMillis;
		}
		long randomBits = ThreadLocalRandom.current().nextLong() & 0x3FFFFFFFFFFFFFFFL;
		long mostSignificantBits = ((millis & 0xFFFFFFFFFFFFL) << 16) | 0x7000L | sequence;
		long leastSignificantBits = 0x8000000000000000L | randomBits;
		return new UUID(mostSignificantBits, leastSignificantBits);
	}
}
