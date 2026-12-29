package cc.fascinated.prism.analytics.actor.tile;

import cc.fascinated.prism.analytics.actor.document.ActorDocument;
import cc.fascinated.prism.analytics.actor.document.Touches.Touch;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/**
 * Where actors came from, as far as one acquisition dimension tells. Actors are counted apart by it, so a count over all
 * of them is the sum over the splits of a dimension.
 *
 * @param dimension  the acquisition dimension, empty for counts over all actors
 * @param origin     what is known
 * @param value      the value, empty unless there is one
 * @param firstEntry the first day the actors entered the project on, 0 unless {@link Origin#ENTERED}
 */
public record Split(String dimension, Origin origin, String value, int firstEntry) {

	/** Counts over all actors. */
	public static final Split NONE = new Split("", Origin.UNSEEN, "", 0);

	private static final byte SEPARATOR = 0;

	/**
	 * What the first event that answers a dimension said.
	 */
	public enum Origin {
		/** It named a value. */
		NAMED,
		/** It did not name one. */
		UNNAMED,
		/** There was none yet, but the actor entered the project. */
		ENTERED,
		/** There was none, and the actor was never seen entering. */
		UNSEEN
	}

	/**
	 * @param dimension an acquisition dimension
	 * @param actor     an actor
	 * @param floorDay  the oldest day that is kept, in days since the epoch
	 * @return the split the actor belongs to
	 */
	static Split of(String dimension, ActorDocument actor, int floorDay) {
		Touch touch = actor.touches().first().get(dimension);
		if (touch != null && touch.at() >= TimeUnit.DAYS.toMillis(floorDay)) {
			return touch.value() == null ? new Split(dimension, Origin.UNNAMED, "", 0)
				: new Split(dimension, Origin.NAMED, touch.value(), 0);
		}
		int firstEntry = actor.firstEntry();
		return firstEntry == ActorDocument.NEVER ? new Split(dimension, Origin.UNSEEN, "", 0)
			: new Split(dimension, Origin.ENTERED, "", firstEntry);
	}

	/**
	 * @param day a day since 1970
	 * @return whether the actors are known to have entered before the day although nothing says yet where they came from
	 */
	public boolean enteredBefore(long day) {
		return origin == Origin.ENTERED && firstEntry < day;
	}

	/**
	 * @param dimension an acquisition dimension
	 * @return what every encoded split of it is at or above
	 */
	static byte[] firstOf(String dimension) {
		return (dimension + (char) SEPARATOR).getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * @param dimension an acquisition dimension
	 * @return what every encoded split of it is below
	 */
	static byte[] endOf(String dimension) {
		return (dimension + (char) (SEPARATOR + 1)).getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * @return the split as it is stored, empty for {@link #NONE}
	 */
	byte[] encode() {
		if (dimension.isEmpty()) {
			return new byte[0];
		}
		String detail = origin == Origin.ENTERED ? Integer.toString(firstEntry) : value;
		return (dimension + (char) SEPARATOR + origin.ordinal() + detail).getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * @param encoded a stored split of a dimension
	 * @return the split
	 */
	static Split decode(byte[] encoded) {
		int separator = 0;
		while (encoded[separator] != SEPARATOR) {
			separator++;
		}
		Origin origin = Origin.values()[encoded[separator + 1] - '0'];
		String detail = new String(Arrays.copyOfRange(encoded, separator + 2, encoded.length), StandardCharsets.UTF_8);
		return new Split(new String(encoded, 0, separator, StandardCharsets.UTF_8), origin,
			origin == Origin.NAMED ? detail : "", origin == Origin.ENTERED ? Integer.parseInt(detail) : 0);
	}
}
