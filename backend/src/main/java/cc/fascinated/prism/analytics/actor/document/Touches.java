package cc.fascinated.prism.analytics.actor.document;

import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The first events of an actor that say where it came from, by the acquisition dimension they answer.
 *
 * @param first the first event of each dimension that had one
 */
public record Touches(Map<String, Touch> first) {

	public static final Touches NONE = new Touches(Map.of());

	/**
	 * @param at    when the event happened, in epoch milliseconds
	 * @param value what it said, null when it did not name the dimension
	 */
	public record Touch(long at, String value) {
	}

	/**
	 * @param dimensions the dimensions an event answers
	 * @param at         when it happened
	 * @return whether every one of them was answered by an earlier event
	 */
	boolean precede(Collection<String> dimensions, long at) {
		for (String dimension : dimensions) {
			Touch touch = first.get(dimension);
			if (touch == null || touch.at() >= at) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @param floorMs the oldest instant that is kept
	 * @return what is stored of the first events: those that are kept
	 */
	Touches from(long floorMs) {
		if (first.values().stream().allMatch((touch) -> touch.at() >= floorMs)) {
			return this;
		}
		return new Touches(first.entrySet().stream().filter((touch) -> touch.getValue().at() >= floorMs)
			.collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue)));
	}

	/**
	 * @return the time of the oldest one, {@link Long#MAX_VALUE} without one
	 */
	long earliest() {
		long earliest = Long.MAX_VALUE;
		for (Touch touch : first.values()) {
			earliest = Math.min(earliest, touch.at());
		}
		return earliest;
	}
}
