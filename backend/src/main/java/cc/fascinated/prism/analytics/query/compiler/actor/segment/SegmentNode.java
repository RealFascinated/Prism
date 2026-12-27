package cc.fascinated.prism.analytics.query.compiler.actor.segment;

import cc.fascinated.prism.common.config.OptionalProperty;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.List;

/**
 * One condition of a segment predicate. Leaves test an actor's events in a UTC date range, and {@code all}, {@code any}
 * and {@code not} combine them. Dates are inclusive and the range is judged in UTC.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
	@JsonSubTypes.Type(value = SegmentNode.All.class, name = "all"),
	@JsonSubTypes.Type(value = SegmentNode.Any.class, name = "any"),
	@JsonSubTypes.Type(value = SegmentNode.Not.class, name = "not"),
	@JsonSubTypes.Type(value = SegmentNode.EventCount.class, name = "event_count"),
	@JsonSubTypes.Type(value = SegmentNode.FirstOccurrence.class, name = "first_occurrence"),
	@JsonSubTypes.Type(value = SegmentNode.PropertyEquals.class, name = "property_equals")
})
public sealed interface SegmentNode permits SegmentNode.All, SegmentNode.Any, SegmentNode.Not,
	SegmentNode.EventCount, SegmentNode.FirstOccurrence, SegmentNode.PropertyEquals {

	/**
	 * Matches actors that match every condition.
	 *
	 * @param nodes the conditions
	 */
	record All(@ArraySchema(minItems = 1, maxItems = 8) List<SegmentNode> nodes) implements SegmentNode {
	}

	/**
	 * Matches actors that match at least one condition.
	 *
	 * @param nodes the conditions
	 */
	record Any(@ArraySchema(minItems = 1, maxItems = 8) List<SegmentNode> nodes) implements SegmentNode {
	}

	/**
	 * Matches the actors that the condition does not match, among the actors a query counts.
	 *
	 * @param node the condition to negate
	 */
	record Not(SegmentNode node) implements SegmentNode {
	}

	/**
	 * Matches actors with between {@code min} and {@code max} events of a name in the range.
	 *
	 * @param eventName the event name, which the project must have recorded
	 * @param min the fewest events, from 1 to 10000
	 * @param max the most events, or empty for no upper bound
	 * @param from the first UTC day counted
	 * @param to the last UTC day counted
	 */
	record EventCount(@JsonProperty("event_name") String eventName, @OptionalProperty Integer min, @OptionalProperty Integer max, @OptionalProperty LocalDate from,
		@OptionalProperty LocalDate to) implements SegmentNode {
	}

	/**
	 * Matches actors whose first event of a name, in all retained history, falls in the range.
	 *
	 * @param eventName the event name, which the project must have recorded
	 * @param from the first UTC day counted
	 * @param to the last UTC day counted
	 */
	record FirstOccurrence(@JsonProperty("event_name") String eventName, @OptionalProperty LocalDate from, @OptionalProperty LocalDate to)
		implements SegmentNode {
	}

	/**
	 * Matches actors with an event of a name in the range whose property equals the value.
	 *
	 * @param eventName the event name, which the project must have recorded
	 * @param property the property key
	 * @param value the text the property must equal
	 * @param from the first UTC day counted
	 * @param to the last UTC day counted
	 */
	record PropertyEquals(@JsonProperty("event_name") String eventName, String property, String value, @OptionalProperty LocalDate from,
		@OptionalProperty LocalDate to) implements SegmentNode {
	}
}
