package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.analytics.actor.model.ActorKindNames;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.dto.RejectedEvent;
import cc.fascinated.prism.analytics.ingest.parse.ParsedEvent;
import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistry;
import cc.fascinated.prism.analytics.ingest.validation.actor.ActorBatchContext;
import cc.fascinated.prism.analytics.ingest.validation.actor.ActorContextValidator;
import cc.fascinated.prism.analytics.ingest.validation.actor.IngestCatalogue.CataloguedEvent;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.common.geo.CountryLookup;
import cc.fascinated.prism.common.time.Rfc3339;
import cc.fascinated.prism.common.validation.Identifier;
import cc.fascinated.prism.common.validation.PropertyKeys;
import cc.fascinated.prism.common.web.ip.IpLiterals;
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
import java.util.UUID;
import org.springframework.stereotype.Component;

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
	 * @param events     the parsed {@code events} array of the request
	 * @param receivedAt server time the request was received
	 * @param skew       {@code receivedAt - sent_at}; added to client timestamps to correct the client clock
	 * @param batch      the key kind, actor rules and event catalogue of the batch
	 * @return accepted (normalised) and rejected events
	 */
	public ValidationResult validate(List<ParsedEvent> events, Instant receivedAt, Duration skew,
		ActorBatchContext batch) {
		boolean managed = !batch.catalogue().managedKeys().isEmpty();
		List<ValidatedEvent> accepted = new ArrayList<>(events.size());
		int[] acceptedIndexes = managed ? new int[events.size()] : null;
		List<RejectedEvent> rejected = new ArrayList<>();
		for (int index = 0; index < events.size(); index++) {
			try {
				ValidatedEvent event = validateEvent(events.get(index), receivedAt, skew, batch);
				if (managed) {
					acceptedIndexes[accepted.size()] = index;
				}
				accepted.add(event);
			} catch (EventRejection rejection) {
				rejected.add(new RejectedEvent(index, rejection.getCode().wireName(), rejection.getMessage()));
			}
		}
		return managed ? withoutUnregisteredValues(accepted, acceptedIndexes, rejected, batch)
			: new ValidationResult(accepted, rejected);
	}

	/**
	 * Applies the managed keys of the batch. A value the registry refuses is either removed from its event (a registry that
	 * drops) or refuses the whole event (any other registry). Each key costs one registry lookup for the whole batch.
	 * The events own their property maps, so a dropped value is removed in place; a dropped value is therefore gone
	 * before the owner checks read the events.
	 */
	private static ValidationResult withoutUnregisteredValues(List<ValidatedEvent> accepted, int[] acceptedIndexes,
		List<RejectedEvent> rejected, ActorBatchContext batch) {
		Map<String, ManagedKeyRegistry> rejecting = new LinkedHashMap<>();
		Map<String, ManagedKeyRegistry> dropping = new LinkedHashMap<>();
		batch.catalogue().managedKeys().forEach((key, registry) ->
			(registry.dropsUnregistered() ? dropping : rejecting).put(key, registry));
		dropRefusedValues(accepted, dropping, batch.projectId());
		if (rejecting.isEmpty()) {
			return new ValidationResult(accepted, rejected);
		}

		Map<String, List<ManagedKeyCheck.IndexedValue>> valuesByKey = new LinkedHashMap<>();
		for (String key : rejecting.keySet()) {
			valuesByKey.put(key, new ArrayList<>());
		}
		Map<String, List<ManagedKeyCheck.OwnedValue>> ownedValuesByKey = new LinkedHashMap<>();
		Map<String, ManagedKeyRegistry> owned = new LinkedHashMap<>();
		Map<String, String> ownerKeys = new LinkedHashMap<>();
		batch.catalogue().managedKeyOwners().forEach((key, ownerKey) -> {
			if (rejecting.containsKey(key)) {
				owned.put(key, rejecting.get(key));
				ownedValuesByKey.put(key, new ArrayList<>());
				ownerKeys.put(key, ownerKey);
			}
		});
		for (int position = 0; position < accepted.size(); position++) {
			Map<String, Object> properties = accepted.get(position).properties();
			int index = acceptedIndexes[position];
			valuesByKey.forEach((key, values) -> {
				if (properties.get(key) instanceof String value) {
					values.add(new ManagedKeyCheck.IndexedValue(index, value));
				}
			});
			ownedValuesByKey.forEach((key, values) -> {
				if (properties.get(key) instanceof String value) {
					String owner = properties.get(ownerKeys.get(key)) instanceof String text ? text : null;
					values.add(new ManagedKeyCheck.OwnedValue(index, value, owner));
				}
			});
		}
		registerMissing(batch.projectId(), owned, ownedValuesByKey);
		Map<Integer, ManagedKeyCheck.Refusal> refused = ManagedKeyCheck.refusedIndexes(batch.projectId(), rejecting,
			valuesByKey);
		refused = ManagedKeyCheck.refusedOwnerMismatches(batch.projectId(), owned, ownedValuesByKey, refused);
		if (refused.isEmpty()) {
			return new ValidationResult(accepted, rejected);
		}
		List<ValidatedEvent> kept = new ArrayList<>(accepted.size());
		List<RejectedEvent> refusedEvents = new ArrayList<>(rejected);
		for (int position = 0; position < accepted.size(); position++) {
			int index = acceptedIndexes[position];
			ManagedKeyCheck.Refusal refusal = refused.get(index);
			if (refusal == null) {
				kept.add(accepted.get(position));
			} else {
				refusedEvents.add(new RejectedEvent(index, refusal.code().wireName(),
					ManagedKeyCheck.refusalMessage(refusal)));
			}
		}
		refusedEvents.sort(Comparator.comparingInt(RejectedEvent::index));
		return new ValidationResult(kept, refusedEvents);
	}

	/**
	 * Lets each owned managed key's registry add the values the batch names before refusals check them.
	 *
	 * @param projectId the project the batch was sent to
	 * @param owned the registry of each owned managed key
	 * @param ownedValuesByKey the values and owners each key's events name
	 */
	private static void registerMissing(UUID projectId, Map<String, ManagedKeyRegistry> owned,
		Map<String, List<ManagedKeyCheck.OwnedValue>> ownedValuesByKey) {
		for (Map.Entry<String, List<ManagedKeyCheck.OwnedValue>> entry : ownedValuesByKey.entrySet()) {
			Map<String, String> owners = new LinkedHashMap<>();
			for (ManagedKeyCheck.OwnedValue ownedValue : entry.getValue()) {
				owners.putIfAbsent(ownedValue.value(), ownedValue.owner());
			}
			if (!owners.isEmpty()) {
				owned.get(entry.getKey()).registerMissing(projectId, owners);
			}
		}
	}

	/**
	 * Removes each dropping key's value from the events whose value the registry refuses. The events stay in the batch
	 * and keep their other properties.
	 */
	private static void dropRefusedValues(List<ValidatedEvent> accepted, Map<String, ManagedKeyRegistry> dropping,
		UUID projectId) {
		for (Map.Entry<String, ManagedKeyRegistry> entry : dropping.entrySet()) {
			String key = entry.getKey();
			List<ManagedKeyCheck.IndexedValue> values = new ArrayList<>();
			for (int position = 0; position < accepted.size(); position++) {
				if (accepted.get(position).properties().get(key) instanceof String value) {
					values.add(new ManagedKeyCheck.IndexedValue(position, value));
				}
			}
			if (values.isEmpty()) {
				continue;
			}
			for (int position : ManagedKeyCheck.refusedIndexes(projectId, Map.of(key, entry.getValue()),
				Map.of(key, values)).keySet()) {
				accepted.get(position).properties().remove(key);
			}
		}
	}

	private ValidatedEvent validateEvent(ParsedEvent event, Instant receivedAt, Duration skew,
		ActorBatchContext batch) {
		if (!event.object()) {
			throw new EventRejection(RejectionCode.INVALID_EVENT, "event must be an object");
		}
		if (event.hasProjectId()) {
			throw new EventRejection(RejectionCode.INVALID_EVENT, "project_id cannot be sent with an event");
		}
		String eventName = validateEventName(event.eventName());
		Instant timestamp = validateTimestamp(event.timestamp(), receivedAt, skew);
		Double value = validateValue(event);
		CataloguedEvent catalogued = batch.catalogue().event(eventName);
		EventDescriptor descriptor = catalogued == null ? null : catalogued.descriptor();
		int propertyLimit = properties.maxPropertiesPerEvent() - (descriptor == null ? 0 : descriptor.enriched().size());
		Map<String, Object> eventProperties = validateProperties(event.properties(), propertyLimit);
		Optional<String> transientAddress = validateClientIp(event.clientIp(), eventName, descriptor,
			eventProperties, batch);
		ActorPair pair = validateActorPair(event, batch);
		Map<String, Object> normalized = actorContextValidator.validate(eventName, catalogued, eventProperties,
			pair == null ? null : pair.rules(), pair == null ? null : pair.id(), batch.catalogue());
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
	 * @param clientIp the top-level {@code client_ip} field, {@code null} when absent or null
	 * @param eventName the event name, already validated
	 * @param descriptor the pack's description of the event, or {@code null} for an event the pack does not describe
	 * @param eventProperties the event's properties, already validated
	 * @param batch the key kind and pack of the batch
	 * @return the literal address, or empty when the field is absent or null
	 */
	private static Optional<String> validateClientIp(Object clientIp, String eventName, EventDescriptor descriptor,
		Map<String, Object> eventProperties, ActorBatchContext batch) {
		if (clientIp == null) {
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
		if (!(clientIp instanceof String address)) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_CONTEXT, "client_ip must be an IPv4 or IPv6 address");
		}
		Optional<String> literal = IpLiterals.parse(address);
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
	private ActorPair validateActorPair(ParsedEvent event, ActorBatchContext batch) {
		Object kindField = event.actorKind();
		Object idField = event.actorId();
		if (kindField == null && idField == null) {
			return null;
		}
		if (idField != null && (!(idField instanceof String id) || id.isBlank()
			|| id.length() > properties.maxStringLength())) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_ID,
				"actor_id must be a non-empty string of at most " + properties.maxStringLength() + " characters");
		}
		if (kindField != null && (!(kindField instanceof String name) || !Identifier.isWellFormed(name))) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_KIND,
				"actor_kind must be lowercase letters, digits and underscores, starting with a letter, at most 32 characters");
		}
		if (kindField == null) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_KIND, "actor_kind is required with actor_id");
		}
		if (idField == null) {
			throw new EventRejection(RejectionCode.INVALID_ACTOR_ID, "actor_id is required with actor_kind");
		}
		String kind = (String) kindField;
		ActorRules rules = batch.rulesByKind().get(kind);
		if (rules == null) {
			throw new EventRejection(RejectionCode.UNKNOWN_ACTOR_KIND,
				"actor_kind " + kind + " is not enabled for this project");
		}
		if (!rules.keyKinds().contains(batch.keyKind())) {
			throw new EventRejection(RejectionCode.ACTOR_KIND_FORBIDDEN,
				"this API key cannot send actor_kind " + kind);
		}
		return new ActorPair(kind, (String) idField, rules);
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

	private String validateEventName(String name) {
		if (name == null || name.isBlank()) {
			throw new EventRejection(RejectionCode.INVALID_EVENT_NAME, "event_name must be a non-empty string");
		}
		if (name.length() > properties.maxEventNameLength()) {
			throw new EventRejection(RejectionCode.INVALID_EVENT_NAME,
				"event_name is longer than " + properties.maxEventNameLength() + " characters");
		}
		return name;
	}

	private Instant validateTimestamp(Object timestamp, Instant receivedAt, Duration skew) {
		if (timestamp == null) {
			return receivedAt.truncatedTo(ChronoUnit.MILLIS);
		}
		if (!(timestamp instanceof String text)) {
			throw new EventRejection(RejectionCode.INVALID_TIMESTAMP, "timestamp must be an RFC 3339 string");
		}
		Instant clientTime;
		try {
			clientTime = Rfc3339.parse(text);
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

	private static Double validateValue(ParsedEvent event) {
		if (event.valueInvalid()) {
			throw new EventRejection(RejectionCode.INVALID_VALUE, "value must be a finite number");
		}
		return event.value();
	}

	/**
	 * Checks the properties of an event, refusing more than the limit the event may store. The returned map is the one the
	 * parser built for this event, so the caller owns it.
	 *
	 * @param parsed the {@code properties} field as parsed
	 * @param limit the most properties the client may send, which is the stored bound less the keys Prism adds
	 * @return the properties in their sent order
	 */
	private Map<String, Object> validateProperties(Object parsed, int limit) {
		if (parsed == null) {
			return new LinkedHashMap<>();
		}
		if (parsed == ParsedEvent.NOT_AN_OBJECT) {
			throw new EventRejection(RejectionCode.INVALID_PROPERTY_VALUE, "properties must be a flat object");
		}
		@SuppressWarnings("unchecked")
		Map<String, Object> sent = (Map<String, Object>) parsed;
		if (sent.size() > limit) {
			throw new EventRejection(RejectionCode.TOO_MANY_PROPERTIES, "more than " + limit + " properties");
		}
		for (Map.Entry<String, Object> entry : sent.entrySet()) {
			String key = entry.getKey();
			if (!PropertyKeys.isValid(key, properties.maxPropertyKeyLength())) {
				throw new EventRejection(RejectionCode.INVALID_PROPERTY_KEY,
					"property key must match [A-Za-z_][A-Za-z0-9_]* and be at most "
						+ properties.maxPropertyKeyLength() + " characters");
			}
			checkPropertyValue(key, entry.getValue());
		}
		return sent;
	}

	private void checkPropertyValue(String key, Object value) {
		if (value instanceof String text && text.length() > properties.maxStringLength()) {
			throw new EventRejection(RejectionCode.INVALID_PROPERTY_VALUE,
				"property " + key + " is longer than " + properties.maxStringLength() + " characters");
		}
		if (value == ParsedEvent.INVALID_PROPERTY_VALUE) {
			throw new EventRejection(RejectionCode.INVALID_PROPERTY_VALUE,
				"property " + key + " must be a string, a number that fits 64 bits, or a boolean");
		}
	}
}
