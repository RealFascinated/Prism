package cc.fascinated.prism.ingest.validation;

import cc.fascinated.prism.ingest.config.IngestProperties;
import cc.fascinated.prism.ingest.dto.RejectedEvent;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Validates and normalises the events of a batch before they reach ClickHouse. ClickHouse only parses rows at flush
 * time, so a single malformed row would fail the whole insert and make the SDK retry a poisoned batch forever;
 * every row that survives this class is guaranteed to insert.
 */
@Component
public class EventValidator {

	/** Safe property key pattern: no dots (a key can never read as a nested path) and never UUID-shaped. */
	private static final Pattern PROPERTY_KEY_PATTERN = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

	private final IngestProperties properties;

	public EventValidator(IngestProperties properties) {
		this.properties = properties;
	}

	/**
	 * Validates every event of a batch.
	 *
	 * @param events     the {@code events} array of the request
	 * @param receivedAt server time the request was received
	 * @param skew       {@code receivedAt - sent_at}; added to client timestamps to correct the client clock
	 * @return accepted (normalised) and rejected events
	 */
	public ValidationResult validate(JsonNode events, Instant receivedAt, Duration skew) {
		List<ValidatedEvent> accepted = new ArrayList<>(events.size());
		List<RejectedEvent> rejected = new ArrayList<>();
		for (int index = 0; index < events.size(); index++) {
			try {
				accepted.add(validateEvent(events.get(index), receivedAt, skew));
			} catch (EventRejection rejection) {
				rejected.add(new RejectedEvent(index, rejection.getCode().wireName(), rejection.getMessage()));
			}
		}
		return new ValidationResult(accepted, rejected);
	}

	private ValidatedEvent validateEvent(JsonNode event, Instant receivedAt, Duration skew) {
		if (!event.isObject()) {
			throw new EventRejection(RejectionCode.INVALID_EVENT_NAME, "event must be an object");
		}
		String eventName = validateEventName(event.get("event_name"));
		Instant timestamp = validateTimestamp(event.get("timestamp"), receivedAt, skew);
		Double value = validateValue(event.get("value"));
		String actorId = validateOptionalString(event.get("actor_id"), "actor_id");
		Map<String, Object> eventProperties = validateProperties(event.get("properties"));
		return new ValidatedEvent(eventName, timestamp, value, actorId, eventProperties);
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
			clientTime = OffsetDateTime.parse(node.stringValue()).toInstant();
		} catch (DateTimeParseException exception) {
			throw new EventRejection(RejectionCode.INVALID_TIMESTAMP, "timestamp must be an RFC 3339 string");
		}
		Instant corrected;
		try {
			corrected = clientTime.plus(skew);
		} catch (ArithmeticException | java.time.DateTimeException exception) {
			throw new EventRejection(RejectionCode.TIMESTAMP_OUT_OF_WINDOW, "timestamp is outside the accepted window");
		}
		if (corrected.isBefore(receivedAt.minus(properties.maxTimestampAge()))
			|| corrected.isAfter(receivedAt.plus(properties.maxTimestampFutureOffset()))) {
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

	private String validateOptionalString(JsonNode node, String field) {
		if (node == null || node.isNull()) {
			return "";
		}
		if (!node.isString() || node.stringValue().length() > properties.maxStringLength()) {
			throw new EventRejection(RejectionCode.INVALID_PROPERTY_VALUE,
				field + " must be a string of at most " + properties.maxStringLength() + " characters");
		}
		return node.stringValue();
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
			if (key.length() > properties.maxPropertyKeyLength() || !PROPERTY_KEY_PATTERN.matcher(key).matches()) {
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
