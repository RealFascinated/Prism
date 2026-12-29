package cc.fascinated.prism.analytics.actor.document;

import java.util.Comparator;

/**
 * Where an actor was seen.
 *
 * @param scope        {@link #ACTOR}, {@link #PARTITION} or {@link #NAME}, numbered as in the actor tables
 * @param partitionKey the partition, empty for the whole actor
 * @param ownPartition at {@link #NAME}, the partition the events came from; empty otherwise
 */
public record PlaceKey(int scope, String partitionKey, String ownPartition) implements Comparable<PlaceKey> {
	/** The scope of the whole actor. */
	public static final int ACTOR = 1;
	/** The scope of the partition an event came from. */
	public static final int PARTITION = 2;
	/** The scope of the partition an event names as its destination. */
	public static final int NAME = 3;

	public static final PlaceKey WHOLE_ACTOR = new PlaceKey(ACTOR, "", "");

	private static final Comparator<PlaceKey> ORDER = Comparator.comparingInt(PlaceKey::scope)
		.thenComparing(PlaceKey::partitionKey).thenComparing(PlaceKey::ownPartition);

	@Override
	public int compareTo(PlaceKey other) {
		return ORDER.compare(this, other);
	}
}
