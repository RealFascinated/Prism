package cc.fascinated.prism.analytics.actor.document;

import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/**
 * Some of the actors of a kind, picked by a checksum of their IDs that ClickHouse and this backend work out alike.
 *
 * @param index the remainder the checksum of the actors has, from 0
 * @param count what the checksum is divided by, a power of two
 */
public record ActorShard(int index, int count) {

	/** All actors. */
	public static final ActorShard EVERYONE = new ActorShard(0, 1);

	private static final int MOST = 1 << 16;

	/**
	 * @return what a statement adds to its conditions to read these actors only; it takes {@code shard} and {@code shards}
	 */
	public String condition() {
		return count == 1 ? "" : " AND CRC32(actor_id) % {shards:UInt32} = {shard:UInt32}";
	}

	/**
	 * @param actorId an actor
	 * @return whether it is one of these
	 */
	public boolean contains(String actorId) {
		if (count == 1) {
			return true;
		}
		CRC32 checksum = new CRC32();
		checksum.update(actorId.getBytes(StandardCharsets.UTF_8));
		return checksum.getValue() % count == index;
	}

	public boolean canBeHalved() {
		return count < MOST;
	}

	public ActorShard firstHalf() {
		return new ActorShard(index, count * 2);
	}

	public ActorShard secondHalf() {
		return new ActorShard(index + count, count * 2);
	}
}
