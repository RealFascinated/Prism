package cc.fascinated.prism.analytics.ingest.validation;

import java.time.Instant;
import java.util.Map;

/**
 * An event that passed validation, normalised and ready to be written.
 *
 * @param eventName  event name
 * @param timestamp  skew-corrected event time (the received time when the client sent none)
 * @param value      numeric value, or {@code null}
 * @param actorKind  actor kind, the unattributed kind when the event carries no actor pair
 * @param actorId    actor id, empty when the event carries no actor pair
 * @param properties flat property map; values are {@link String}, {@link Long}, {@link Double} or {@link Boolean}
 */
public record ValidatedEvent(
	String eventName,
	Instant timestamp,
	Double value,
	String actorKind,
	String actorId,
	Map<String, Object> properties) {
}
