package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.analytics.actor.model.ActorKindNames;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.dto.RejectedEvent;
import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistry;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.common.geo.CountryLookup;
import cc.fascinated.prism.common.time.Rfc3339;
import cc.fascinated.prism.common.validation.PropertyKeys;
import cc.fascinated.prism.common.web.IpLiterals;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Validates and normalises the events of a batch before they reach ClickHouse. ClickHouse only parses rows at flush
 * time, so a single malformed row would fail the whole insert and make the SDK retry a poisoned batch forever;
 * every row that survives this class is guaranteed to insert.
 * <p>
 * Country is the one value resolved here: an address is looked up in memory and only the country is kept, so no address
 * reaches a {@link ValidatedEvent}.
 */
@Component
public class EventValidator {

	/** The top-level event field that carries a transient entry address, read at ingest and never stored. */
	static final String CLIENT_IP_FIELD = "client_ip";
	/** The property that carries the country, filled in by Prism on events whose pack enriches it. */
	static final String COUNTRY_KEY = "country";

	private final IngestProperties properties;
	private final ActorContextValidator actorContextValidator;
	private final CountryLookup countryLookup;

	public EventValidator(IngestProperties properties, ActorContextValidator actorContextValidator,
		CountryLookup countryLookup) {
		this.properties = properties;
		this.actorContextValidator = actorContextValidator;
		this.countryLookup = countryLookup;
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
		List<Integer> acceptedIndexes = new ArrayList<>(events.size());
		List<RejectedEvent> rejected = new ArrayList<>();
		for (int index = 0; index < events.size(); index++) {
			try {
				accepted.add(validateEvent(events.get(index), receivedAt, skew, batch));
				acceptedIndexes.add(index);
			} catch (EventRejection rejection) {
				rejected.add(new RejectedEvent(index, rejection.getCode().wireName(), rejection.getMessage()));
			}
		}
		return withoutUnregisteredValues(accepted, acceptedIndexes, rejected, batch);
	}

	/**
	 * Applies the managed keys of the batch. A value the registry refuses is either removed from its event (a registry that
	 * drops) or refuses the whole event (any other registry). Each key costs one registry lookup for the whole batch.
	 */
	private static ValidationResult withoutUnregisteredValues(List<ValidatedEvent> accepted,
		List<Integer> acceptedIndexes, List<RejectedEvent> rejected, ActorBatchContext batch) {
		if (batch.managedKeys().isEmpty()) {
			return new ValidationResult(accepted, rejected);
		}
		Map<String, ManagedKeyRegistry> rejecting = new LinkedHashMap<>();
		Map<String, ManagedKeyRegistry> dropping = new LinkedHashMap<>();
		batch.managedKeys().forEach((key, registry) ->
			(registry.dropsUnregistered() ? dropping : rejecting).put(key, registry));
		List<ValidatedEvent> stored = withoutDroppedValues(accepted, acceptedIndexes, dropping, batch.projectId());

		Map<String, List<ManagedKeyCheck.IndexedValue>> valuesByKey = new LinkedHashMap<>();
		for (String key : rejecting.keySet()) {
			valuesByKey.put(key, indexedValues(stored, acceptedIndexes, key));
		}
		Map<Integer, ManagedKeyCheck.Refusal> refused = ManagedKeyCheck.refusedIndexes(batch.projectId(), rejecting,
			valuesByKey);
		Map<String, ManagedKeyRegistry> owned = new LinkedHashMap<>();
		Map<String, List<ManagedKeyCheck.OwnedValue>> ownedValuesByKey = new LinkedHashMap<>();
		for (Map.Entry<String, String> ownerKey : batch.managedKeyOwners().entrySet()) {
			if (rejecting.containsKey(ownerKey.getKey())) {
				owned.put(ownerKey.getKey(), rejecting.get(ownerKey.getKey()));
				ownedValuesByKey.put(ownerKey.getKey(), ownedValues(stored, acceptedIndexes, ownerKey.getKey(),
					ownerKey.getValue()));
			}
		}
		refused = ManagedKeyCheck.refusedOwnerMismatches(batch.projectId(), owned, ownedValuesByKey, refused);
		List<ValidatedEvent> kept = new ArrayList<>(stored.size());
		List<RejectedEvent> refusedEvents = new ArrayList<>(rejected);
		for (int position = 0; position < stored.size(); position++) {
			int index = acceptedIndexes.get(position);
			ManagedKeyCheck.Refusal refusal = refused.get(index);
			if (refusal == null) {
				kept.add(stored.get(position));
			} else {
				refusedEvents.add(new RejectedEvent(index, refusal.code().wireName(),
					ManagedKeyCheck.refusalMessage(refusal)));
			}
		}
		refusedEvents.sort(Comparator.comparingInt(RejectedEvent::index));
		return new ValidationResult(kept, refusedEvents);
	}

	/**
	 * Removes each dropping key's value from the events whose value the registry refuses. The events stay in the batch
	 * and keep their other properties.
	 */
	private static List<ValidatedEvent> withoutDroppedValues(List<ValidatedEvent> accepted,
		List<Integer> acceptedIndexes, Map<String, ManagedKeyRegistry> dropping, UUID projectId) {
		List<ValidatedEvent> current = accepted;
		for (Map.Entry<String, ManagedKeyRegistry> entry : dropping.entrySet()) {
			String key = entry.getKey();
			List<ManagedKeyCheck.IndexedValue> values = indexedValues(current, acceptedIndexes, key);
			if (values.isEmpty()) {
				continue;
			}
			Set<Integer> unlisted = ManagedKeyCheck.refusedIndexes(projectId, Map.of(key, entry.getValue()),
				Map.of(key, values)).keySet();
			List<ValidatedEvent> next = new ArrayList<>(current.size());
			for (int position = 0; position < current.size(); position++) {
				ValidatedEvent event = current.get(position);
				if (!unlisted.contains(acceptedIndexes.get(position))) {
					next.add(event);
					continue;
				}
				Map<String, Object> properties = new LinkedHashMap<>(event.properties());
				properties.remove(key);
				next.add(new ValidatedEvent(event.eventName(), event.timestamp(), event.value(), event.actorKind(),
					event.actorId(), properties));
			}
			current = next;
		}
		return current;
	}

	/**
	 * Collects the string value of a key from each accepted event, tagged with the event's batch index.
	 */
	private static List<ManagedKeyCheck.IndexedValue> indexedValues(List<ValidatedEvent> events,
		List<Integer> acceptedIndexes, String key) {
		List<ManagedKeyCheck.IndexedValue> values = new ArrayList<>();
		for (int position = 0; position < events.size(); position++) {
			if (events.get(position).properties().get(key) instanceof String value) {
				values.add(new ManagedKeyCheck.IndexedValue(acceptedIndexes.get(position), value));
			}
		}
		return values;
	}

	/**
	 * Collects the string value of an owned key from each accepted event, with the owner the event names in its owner
	 * property.
	 */
	private static List<ManagedKeyCheck.OwnedValue> ownedValues(List<ValidatedEvent> events,
		List<Integer> acceptedIndexes, String key, String ownerKey) {
		List<ManagedKeyCheck.OwnedValue> values = new ArrayList<>();
		for (int position = 0; position < events.size(); position++) {
			ValidatedEvent event = events.get(position);
			if (event.properties().get(key) instanceof String value) {
				String owner = event.properties().get(ownerKey) instanceof String text ? text : null;
				values.add(new ManagedKeyCheck.OwnedValue(acceptedIndexes.get(position), value, owner));
			}
		}
		return values;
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
		EventDescriptor descriptor = batch.eventsByName().get(eventName);
		int propertyLimit = properties.maxPropertiesPerEvent() - (descriptor == null ? 0 : descriptor.enriched().size());
		Map<String, Object> eventProperties = validateProperties(event.get("properties"), propertyLimit);
		Optional<String> transientAddress = validateClientIp(event.get(CLIENT_IP_FIELD), eventName, descriptor,
			eventProperties, batch);
		ActorPair pair = validateActorPair(event, batch);
		Map<String, Object> normalized = pair == null
			? actorContextValidator.validate(eventName, eventProperties, null, null, batch)
			: actorContextValidator.validate(eventName, eventProperties, pair.rules(), pair.id(), batch);
		countryOf(descriptor, transientAddress, batch).ifPresent((country) -> normalized.put(COUNTRY_KEY, country));
		if (pair == null) {
			return new ValidatedEvent(eventName, timestamp, value, ActorKindNames.UNATTRIBUTED, "", normalized);
		}
		return new ValidatedEvent(eventName, timestamp, value, pair.kind(), pair.id(), normalized);
	}

	/**
	 * Reads the transient entry address of an event. Only a SECRET key may send it, only on an event whose pack declares it
	 * transient, and only with a layer the event declares. The address is checked as a strict literal and then used by the
	 * caller for a lookup only; no rejection repeats it.
	 *
	 * @param node the top-level {@code client_ip} field, or {@code null} when absent
	 * @param eventName the event name, already validated
	 * @param descriptor the pack's description of the event, or {@code null} for an event the pack does not describe
	 * @param eventProperties the event's properties, already validated
	 * @param batch the key kind and pack of the batch
	 * @return the literal address, or empty when the field is absent or null
	 */
	private static Optional<String> validateClientIp(JsonNode node, String eventName, EventDescriptor descriptor,
		Map<String, Object> eventProperties, ActorBatchContext batch) {
		if (node == null || node.isNull()) {
			return Optional.empty();
		}
		if (batch.keyKind() != ApiKeyKind.SECRET) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_CONTEXT, "client_ip is only accepted with a SECRET key");
		}
		if (descriptor == null || !descriptor.transientFields().contains(CLIENT_IP_FIELD)) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_CONTEXT, "client_ip is not accepted on " + eventName);
		}
		if (eventProperties.containsKey(CLIENT_IP_FIELD)) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_CONTEXT,
				"client_ip must be sent as its own field, not inside properties");
		}
		if (!(eventProperties.get(ActorContextValidator.LAYER_KEY) instanceof String layer)
			|| !descriptor.layers().contains(layer)) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_CONTEXT, "client_ip needs a layer that " + eventName
				+ " declares");
		}
		if (!node.isString()) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_CONTEXT, "client_ip must be an IPv4 or IPv6 address");
		}
		Optional<String> literal = IpLiterals.parse(node.stringValue());
		if (literal.isEmpty()) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_CONTEXT, "client_ip must be an IPv4 or IPv6 address");
		}
		return literal;
	}

	/**
	 * Resolves the country of an event whose pack enriches it. The transient address of an entry event wins; otherwise the
	 * browser address of a PUBLIC key's batch is used, so only page views from a browser get one.
	 *
	 * @param descriptor the pack's description of the event, or {@code null}
	 * @param transientAddress the entry address the event carried, or empty
	 * @param batch the batch, which carries the browser address when the request came from a browser
	 * @return the uppercase country code, or empty when none applies or none is known
	 */
	private Optional<String> countryOf(EventDescriptor descriptor, Optional<String> transientAddress, ActorBatchContext batch) {
		if (descriptor == null || !descriptor.enriched().contains(COUNTRY_KEY)) {
			return Optional.empty();
		}
		if (transientAddress.isPresent()) {
			return countryLookup.lookup(transientAddress.get());
		}
		if (descriptor.transientFields().isEmpty()) {
			return batch.browserAddress().flatMap(countryLookup::lookup);
		}
		return Optional.empty();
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

	/**
	 * Reads the properties of an event, refusing more than the limit the event may store.
	 *
	 * @param node the {@code properties} field, or {@code null}
	 * @param limit the most properties the client may send, which is the stored bound less the keys Prism adds
	 * @return the properties in their sent order
	 */
	private Map<String, Object> validateProperties(JsonNode node, int limit) {
		if (node == null || node.isNull()) {
			return new LinkedHashMap<>();
		}
		if (!node.isObject()) {
			throw new EventRejection(RejectionCode.INVALID_PROPERTY_VALUE, "properties must be a flat object");
		}
		if (node.size() > limit) {
			throw new EventRejection(RejectionCode.TOO_MANY_PROPERTIES, "more than " + limit + " properties");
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
