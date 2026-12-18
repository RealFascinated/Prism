package cc.fascinated.prism.analytics.ingest.parse;

import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * An ingest body read once, before any of it is judged, so the fence and the actor kinds' rules can be resolved ahead of
 * the errors of the body.
 *
 * @param valid       whether the body is a JSON object; when it is not, only {@link #INVALID} is used
 * @param batchId     the {@code batch_id} string, or {@code null} when it is absent or not a string
 * @param sentAt      the {@code sent_at} string, or {@code null} when it is absent or not a string
 * @param eventsShape what the {@code events} field was
 * @param events      the elements of the {@code events} array, empty unless it was an array
 * @param metricsShape what the {@code metrics} field was
 * @param metrics     the elements of the {@code metrics} array, empty unless it was an array
 * @param actorKinds  every well-formed actor kind the events name
 */
public record ParsedBatch(boolean valid, String batchId, String sentAt, Shape eventsShape, List<ParsedEvent> events,
	Shape metricsShape, List<JsonNode> metrics, Set<String> actorKinds) {

	/** A body that is not a JSON object or that could not be read as JSON. */
	public static final ParsedBatch INVALID = new ParsedBatch(false, null, null, Shape.ABSENT, List.of(), Shape.ABSENT,
		List.of(), Set.of());

	/** What a field that should hold an array held. */
	public enum Shape {
		/** The field is absent or {@code null}. */
		ABSENT,
		/** The field is an array. */
		ARRAY,
		/** The field is anything else. */
		OTHER
	}
}
