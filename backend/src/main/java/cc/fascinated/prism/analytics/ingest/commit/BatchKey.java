package cc.fascinated.prism.analytics.ingest.commit;

import cc.fascinated.prism.common.security.crypto.HashUtils;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.util.UUID;

/**
 * Identifies one client batch across retries: 128 bits of the SHA-256 of the project and the client's batch id. The
 * project is part of the hash so two projects can never collide on a client-chosen batch id.
 *
 * @param high the first 64 bits
 * @param low  the last 64 bits
 */
public record BatchKey(long high, long low) {

	/**
	 * Derives the key of a batch.
	 *
	 * @param projectId the project the batch belongs to
	 * @param batchId   the client-chosen batch id
	 * @return the key, equal for every retry of the batch
	 */
	public static BatchKey of(UUID projectId, UUID batchId) {
		ByteBuffer digest = ByteBuffer.wrap(HashUtils.sha256(projectId + ":" + batchId));
		return new BatchKey(digest.getLong(), digest.getLong());
	}

	/**
	 * Reads a key back from the unsigned 128-bit integer ClickHouse stores it as.
	 *
	 * @param value the number, between 0 and 2^128 - 1
	 * @return the key
	 */
	public static BatchKey of(BigInteger value) {
		return new BatchKey(value.shiftRight(64).longValue(), value.longValue());
	}

	/**
	 * Reads a key back from the 128-bit value Postgres stores it as.
	 *
	 * @param value the value
	 * @return the key
	 */
	public static BatchKey of(UUID value) {
		return new BatchKey(value.getMostSignificantBits(), value.getLeastSignificantBits());
	}

	/**
	 * The key as the 128-bit value Postgres stores.
	 *
	 * @return the value
	 */
	public UUID toUuid() {
		return new UUID(high, low);
	}

	/**
	 * The key as the unsigned 128-bit integer ClickHouse stores it as.
	 *
	 * @return the number
	 */
	public BigInteger toBigInteger() {
		return new BigInteger(1, ByteBuffer.allocate(16).putLong(high).putLong(low).array());
	}
}
