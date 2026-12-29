package cc.fascinated.prism.analytics.actor.service.session.replay;

import java.util.Map;
import java.util.UUID;

/**
 * One stored event of an actor, with only the properties the reader was asked for.
 *
 * @param projectId the project
 * @param actorKind the kind of the actor
 * @param actorId the actor
 * @param group the ingest group that stored the event
 * @param name the event name
 * @param at event time in epoch milliseconds
 * @param receivedAt receipt time in epoch milliseconds
 * @param positions where each property key is in {@code values}, shared by all events of one read
 * @param values the property values as text, {@code null} for a property the event does not have
 */
public record ActorEvent(UUID projectId, String actorKind, String actorId, long group, String name, long at,
	long receivedAt, Map<String, Integer> positions, String[] values) {

	/**
	 * Reads one property.
	 *
	 * @param key the property key, or {@code null} for no property
	 * @return the value as text, or {@code null} when the event does not have it
	 */
	public String text(String key) {
		if (key == null) {
			return null;
		}
		Integer position = positions.get(key);
		return position == null ? null : values[position];
	}

	/**
	 * Reads one property as whole milliseconds.
	 *
	 * @param key the property key, or {@code null} for no property
	 * @return the value without its fraction, or {@code null} when the event does not have it or it is no number
	 */
	public Long millis(String key) {
		String text = text(key);
		if (text == null) {
			return null;
		}
		try {
			return (long) Double.parseDouble(text);
		} catch (NumberFormatException notANumber) {
			return null;
		}
	}
}
