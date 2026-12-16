package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.analytics.actor.model.ActorKindNames;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.common.time.Rfc3339;
import cc.fascinated.prism.common.validation.PropertyKeys;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.dto.RejectedEvent;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Validates and normalises the events of a batch before they reach ClickHouse. ClickHouse only parses rows at flush
 * time, so a single malformed row would fail the whole insert and make the SDK retry a poisoned batch forever;
 * every row that survives this class is guaranteed to insert.
 */
@Component
public class EventValidator {

	private final IngestProperties properties;
	private final ActorContextValidator actorContextValidator;

	public EventValidator(IngestProperties properties, ActorContextValidator actorContextValidator) {
		this.properties = properties;
		this.actorContextValidator = actorContextValidator;
	}

	/**
	 * Validates every event of a batch.
	 *
	 * @param events     the {@code events} array of the request
	 * @param receivedAt server time the request was received
	 * @param skew       {@code receivedAt - sent_at}; added to client timestamps to correct the client clock
	 * @param batch      the key kind, actor rules and event catalogue of the batch
	 * @return accepted (normalised) and rejected events
	 */
	public ValidationResult validate(JsonNode events, Instant receivedAt, Duration skew, ActorBatchContext batch) {
		List<ValidatedEvent> accepted = new ArrayList<>(events.size());
		List<RejectedEvent> rejected = new ArrayList<>();
		for (int index = 0; index < events.size(); index++) {
			try {
				accepted.add(validateEvent(events.get(index), receivedAt, skew, batch));
			} catch (EventRejection rejection) {
				rejected.add(new RejectedEvent(index, rejection.getCode().wireName(), rejection.getMessage()));
			}
		}
		return new ValidationResult(accepted, rejected);
	}

	private ValidatedEvent validateEvent(JsonNode event, Instant receivedAt, Duration skew, ActorBatchContext batch) {
		if (!event.isObject()) {
			throw new EventRejection(RejectionCode.INVALID_EVENT, "event must be an object");
		}
		if (event.has("project_id")) {
			throw new EventRejection(RejectionCode.INVALID_EVENT, "project_id cannot be sent with an event");
		}
		String eventName = validateEventName(event.get("event_name"));
		Instant timestamp = validateTimestamp(event.get("timestamp"), receivedAt, skew);
		Double value = validateValue(event.get("value"));
		ActorPair pair = validateActorPair(event, batch);
		Map<String, Object> eventProperties = validateProperties(event.get("properties"));
		if (pair == null) {
			Map<String, Object> normalized = actorContextValidator.validate(eventName, eventProperties, null, null,
				batch);
			return new ValidatedEvent(eventName, timestamp, value, ActorKindNames.UNATTRIBUTED, "", normalized);
		}
		Map<String, Object> normalized = actorContextValidator.validate(eventName, eventProperties, pair.rules(),
			pair.id(), batch);
		return new ValidatedEvent(eventName, timestamp, value, pair.kind(), pair.id(), normalized);
	}

	/**
	 * Reads the actor pair of an event. Both fields are absent or both are valid; an explicit null is not absent.
	 * The id is checked first, so a malformed id is reported before the kind is looked at.
	 *
	 * @param event the event object
	 * @param batch the batch whose resolved rules decide whether the kind is enabled and allowed for the key
	 * @return the pair, or {@code null} when the event carries neither field
	 */
	private ActorPair validateActorPair(JsonNode event, ActorBatchContext batch) {
		JsonNode kindNode = event.get("actor_kind");
		JsonNode idNode = event.get("actor_id");
		if (kindNode == null && idNode == null) {
			return null;
		}
		if (idNode != null && (!idNode.isString() || idNode.stringValue().isBlank()
			|| idNode.stringValue().length() > properties.maxStringLength())) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_ID,
				"actor_id must be a non-empty string of at most " + properties.maxStringLength() + " characters");
		}
		if (kindNode != null && (!kindNode.isString() || !ActorKindNames.isWellFormed(kindNode.stringValue()))) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_KIND,
				"actor_kind must be lowercase letters, digits and underscores, starting with a letter, at most 32 characters");
		}
		if (kindNode == null) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_KIND, "actor_kind is required with actor_id");
		}
		if (idNode == null) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_ID, "actor_id is required with actor_kind");
		}
		String kind = kindNode.stringValue();
		ActorRules rules = batch.rulesByKind().get(kind);
		if (rules == null) {
			throw new EventRejection(RejectionCode.UNKNOWN_ACTOR_KIND,
				"actor_kind " + kind + " is not enabled for this project");
		}
		if (!rules.keyKinds().contains(batch.keyKind())) {
			throw new EventRejection(RejectionCode.ACTOR_KIND_FORBIDDEN,
				"this API key cannot send actor_kind " + kind);
		}
		return new ActorPair(kind, idNode.stringValue(), rules);
	}

	/**
	 * An event's actor pair after its kind and id passed the checks that need no rules.
	 *
	 * @param kind  the enabled kind the event names
	 * @param id    the actor id, case-sensitive
	 * @param rules the published rules of the kind
	 */
	private record ActorPair(String kind, String id, ActorRules rules) {
	}

	private String validateEventName(JsonNode node) {
		if (node == null || !node.isString() || node.stringValue().isBlank()) {
			throw new EventRejection(RejectionCode.INVALID_EVENT_NAME, "event_name must be a non-empty string");
		}
		String name = node.stringValue();
		if (name.length() > properties.maxEventNameLength()) {
			throw new EventRejection(RejectionCode.INVALID_EVENT_NAME,
				"event_name is longer than " + properties.maxEventNameLength() + " characters");
		}
		return name;
	}

	private Instant validateTimestamp(JsonNode node, Instant receivedAt, Duration skew) {
		if (node == null || node.isNull()) {
			return receivedAt.truncatedTo(ChronoUnit.MILLIS);
		}
		if (!node.isString()) {
			throw new EventRejection(RejectionCode.INVALID_TIMESTAMP, "timestamp must be an RFC 3339 string");
		}
		Instant clientTime;
		try {
			clientTime = Rfc3339.parse(node.stringValue());
		} catch (DateTimeParseException exception) {
			throw new EventRejection(RejectionCode.INVALID_TIMESTAMP, "timestamp must be an RFC 3339 string");
		}
		Instant corrected;
		try {
			corrected = clientTime.plus(skew);
		} catch (ArithmeticException | java.time.DateTimeException exception) {
			throw new EventRejection(RejectionCode.TIMESTAMP_OUT_OF_WINDOW, "timestamp is outside the accepted window");
		}
		if (TimestampWindows.isOutside(corrected, receivedAt, properties)) {
			throw new EventRejection(RejectionCode.TIMESTAMP_OUT_OF_WINDOW,
				"timestamp is more than " + properties.maxTimestampAge().toDays() + " days in the past or more than "
					+ properties.maxTimestampFutureOffset().toHours() + " hour in the future");
		}
		return corrected.truncatedTo(ChronoUnit.MILLIS);
	}

	private Double validateValue(JsonNode node) {
		if (node == null || node.isNull()) {
			return null;
		}
		if (!node.isNumber() || !Double.isFinite(node.doubleValue())) {
			throw new EventRejection(RejectionCode.INVALID_VALUE, "value must be a finite number");
		}
		return node.doubleValue();
	}

	private Map<String, Object> validateProperties(JsonNode node) {
		if (node == null || node.isNull()) {
			return Map.of();
		}
		if (!node.isObject()) {
			throw new EventRejection(RejectionCode.INVALID_PROPERTY_VALUE, "properties must be a flat object");
		}
		if (node.size() > properties.maxPropertiesPerEvent()) {
			throw new EventRejection(RejectionCode.TOO_MANY_PROPERTIES,
				"more than " + properties.maxPropertiesPerEvent() + " properties");
		}
		Map<String, Object> result = new LinkedHashMap<>();
		for (Map.Entry<String, JsonNode> entry : node.properties()) {
			String key = entry.getKey();
			if (!PropertyKeys.isValid(key, properties.maxPropertyKeyLength())) {
				throw new EventRejection(RejectionCode.INVALID_PROPERTY_KEY,
					"property key must match [A-Za-z_][A-Za-z0-9_]* and be at most "
						+ properties.maxPropertyKeyLength() + " characters");
			}
			result.put(key, validatePropertyValue(key, entry.getValue()));
		}
		return result;
	}

	private Object validatePropertyValue(String key, JsonNode value) {
		if (value.isString()) {
			if (value.stringValue().length() > properties.maxStringLength()) {
				throw new EventRejection(RejectionCode.INVALID_PROPERTY_VALUE,
					"property " + key + " is longer than " + properties.maxStringLength() + " characters");
			}
			return value.stringValue();
		}
		if (value.isBoolean()) {
			return value.booleanValue();
		}
		if (value.isIntegralNumber() && value.canConvertToLong()) {
			return value.longValue();
		}
		if (value.isNumber() && !value.isIntegralNumber() && Double.isFinite(value.doubleValue())) {
			return value.doubleValue();
		}
		throw new EventRejection(RejectionCode.INVALID_PROPERTY_VALUE,
			"property " + key + " must be a string, a number that fits 64 bits, or a boolean");
	}
}
