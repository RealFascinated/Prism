package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Acquisition;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamId;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.ActorRulesValidator;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventField;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventLayer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Applies what a pack and an actor kind declare to one event: the catalogue's fields and layers, the kind's identity
 * and required context, the stream bounds of lifecycle events and the reserved trait snapshot. Only the names that a
 * pack or preset declares are checked here, so a new game or kind needs no change in this class.
 * <p>
 * Events that the catalogue does not describe are only checked against the kind they name, so custom events keep
 * working in every project.
 */
@Component
public class ActorContextValidator {

	/** The key Prism fills in from the client address; clients may not send it on any catalogued event. */
	static final String ENRICHED_KEY = "country";

	/** The key a proxy uses to name the backend a player joins or is moved to. */
	static final String TO_SERVER_KEY = "to_server";

	/** The key a proxy uses to name the backend a player leaves or is moved from. */
	static final String FROM_SERVER_KEY = "from_server";

	public static final String LAYER_KEY = "layer";
	static final String REJOIN_GRACE_KEY = "rejoin_grace_ms";
	static final String QUIT_REASON_KEY = "reason";
	static final String ACTIVE_KEY = "active_ms";
	static final String WINDOW_KEY = "window_ms";
	public static final String TRAIT_REVISION_KEY = "trait_revision";

	/** The longest rejoin grace a client may freeze into an entry event, in milliseconds. */
	static final long MAX_REJOIN_GRACE_MILLIS = 300_000;

	/** The longest activity window a backend report may cover, in milliseconds. */
	static final long MAX_ACTIVITY_WINDOW_MILLIS = 300_000;

	/** The longest backend name or quit reason, in characters. */
	static final int MAX_NAME_LENGTH = 64;

	private final IngestProperties properties;

	public ActorContextValidator(IngestProperties properties) {
		this.properties = properties;
	}

	/**
	 * Checks one event's context and returns it with normalised values.
	 *
	 * @param eventName  the event name, already validated
	 * @param context    the flat properties of the event, already validated
	 * @param rules      the published rules of the event's actor kind, or {@code null} when the event carries no pair
	 * @param actorId    the event's actor id, or {@code null} when the event carries no pair
	 * @param batch      the batch the event belongs to
	 * @return the properties with normalised values, in the same order
	 * @throws EventRejection 400-level rejection with {@code invalid_actor_context} or {@code invalid_activity_window}
	 */
	Map<String, Object> validate(String eventName, Map<String, Object> context, ActorRules rules, String actorId,
		ActorBatchContext batch) {
		Map<String, Object> normalized = new LinkedHashMap<>(context);
		EventDescriptor descriptor = batch.eventsByName().get(eventName);
		if (descriptor != null) {
			checkDeclaredFields(descriptor, normalized, rules, batch);
			checkLayer(descriptor, normalized, rules);
		}
		if (rules == null) {
			if (ActorRulesValidator.RESERVED_TRAITS_EVENT.equals(eventName)) {
				throw invalidContext("prism.actor_traits must carry actor_kind and actor_id");
			}
			return normalized;
		}
		checkIdentity(rules, actorId, normalized);
		checkRequired(rules, normalized);
		checkStreams(eventName, rules, normalized);
		if (ActorRulesValidator.RESERVED_TRAITS_EVENT.equals(eventName)) {
			checkTraitRevision(normalized);
		}
		return normalized;
	}

	/**
	 * Refuses keys that a pack declares for other events and normalises the fields this event declares. The reserved
	 * key is refused even where the pack declares it, because Prism fills it in itself.
	 */
	private void checkDeclaredFields(EventDescriptor descriptor, Map<String, Object> context, ActorRules rules,
		ActorBatchContext batch) {
		Set<String> declaredHere = descriptor.fields().stream().map(EventField::key).collect(Collectors.toSet());
		Set<String> declaredAnywhere = batch.eventsByName().values().stream()
			.flatMap((event) -> event.fields().stream()).map(EventField::key).collect(Collectors.toSet());
		for (String key : context.keySet()) {
			if (declaredAnywhere.contains(key) && !declaredHere.contains(key)) {
				throw invalidContext("Property " + key + " is not accepted on " + descriptor.name());
			}
		}
		for (EventField field : descriptor.fields()) {
			Object value = context.get(field.key());
			if (value == null) {
				continue;
			}
			if (ENRICHED_KEY.equals(field.key())) {
				throw invalidContext(ENRICHED_KEY + " is set by Prism and cannot be sent");
			}
			if (!(value instanceof String text)) {
				throw invalidContext(field.key() + " must be a string");
			}
			context.put(field.key(), normalizeString(field.format(), field.key(), text, rules));
		}
	}

	/**
	 * Requires a layer from the event's declared layers when the kind is lifecycle, and checks any layer sent.
	 */
	private static void checkLayer(EventDescriptor descriptor, Map<String, Object> context, ActorRules rules) {
		Object layer = context.get(LAYER_KEY);
		if (layer == null) {
			if (rules != null && rules.mode() == Mode.LIFECYCLE) {
				throw invalidContext("layer is required on " + descriptor.name());
			}
			return;
		}
		Set<String> allowed = descriptor.layers().stream().map(EventLayer::name)
			.map((name) -> name.toLowerCase(Locale.ROOT)).collect(Collectors.toSet());
		if (!(layer instanceof String text) || !allowed.contains(text)) {
			throw invalidContext("layer must be " + String.join(" or ", allowed.stream().sorted().toList())
				+ " on " + descriptor.name());
		}
	}

	/**
	 * Checks the actor id against the kind's identity: the pair's own id when the identity is {@code actor_id}, otherwise
	 * the property the identity names.
	 */
	private void checkIdentity(ActorRules rules, String actorId, Map<String, Object> context) {
		Identity identity = rules.identity();
		if ("actor_id".equals(identity.field())) {
			normalizeString(identity.format(), "actor_id", actorId, rules);
			return;
		}
		requireString(identity.field(), identity.format(), context, rules);
	}

	private void checkRequired(ActorRules rules, Map<String, Object> context) {
		for (Map.Entry<String, ValueFormat> required : rules.required().entrySet()) {
			requireString(required.getKey(), required.getValue(), context, rules);
		}
	}

	private void checkStreams(String eventName, ActorRules rules, Map<String, Object> context) {
		for (Stream stream : rules.streams()) {
			if (eventName.equals(stream.join())) {
				checkRejoinGrace(context);
				checkOptionalName(TO_SERVER_KEY, context);
			}
			if (eventName.equals(stream.switchEvent())) {
				checkOptionalName(TO_SERVER_KEY, context);
				checkOptionalName(FROM_SERVER_KEY, context);
			}
			if (eventName.equals(stream.quit())) {
				checkOptionalName(FROM_SERVER_KEY, context);
				checkQuitReason(context);
			}
			boolean backendReport = stream.id() == StreamId.BACKEND
				&& (eventName.equals(stream.heartbeat()) || eventName.equals(stream.quit()));
			if (backendReport) {
				checkActivityWindow(context);
			}
		}
	}

	private static void checkRejoinGrace(Map<String, Object> context) {
		Object grace = context.get(REJOIN_GRACE_KEY);
		if (grace == null) {
			return;
		}
		if (!(grace instanceof Long millis) || millis < 0 || millis > MAX_REJOIN_GRACE_MILLIS) {
			throw invalidContext(REJOIN_GRACE_KEY + " must be a whole number from 0 to " + MAX_REJOIN_GRACE_MILLIS);
		}
	}

	private static void checkOptionalName(String key, Map<String, Object> context) {
		Object name = context.get(key);
		if (name != null && !isBoundedName(name)) {
			throw invalidContext(key + " must be 1 to " + MAX_NAME_LENGTH + " characters");
		}
	}

	private static void checkQuitReason(Map<String, Object> context) {
		Object reason = context.get(QUIT_REASON_KEY);
		if (!(reason instanceof String text) || text.isEmpty() || text.length() > MAX_NAME_LENGTH
			|| !ActorValueFormats.isText(text)) {
			throw invalidContext(QUIT_REASON_KEY + " is required and must be 1 to " + MAX_NAME_LENGTH
				+ " characters");
		}
	}

	/**
	 * Requires the active and window durations of a backend report, with {@code 0 <= active <= window <= 5 min}.
	 */
	private static void checkActivityWindow(Map<String, Object> context) {
		Object active = context.get(ACTIVE_KEY);
		Object window = context.get(WINDOW_KEY);
		boolean valid = active instanceof Long activeMillis && window instanceof Long windowMillis
			&& activeMillis >= 0 && activeMillis <= windowMillis && windowMillis <= MAX_ACTIVITY_WINDOW_MILLIS;
		if (!valid) {
			throw new EventRejection(RejectionCode.INVALID_ACTIVITY_WINDOW, "active_ms and window_ms must be whole "
				+ "numbers with 0 <= active_ms <= window_ms <= " + MAX_ACTIVITY_WINDOW_MILLIS);
		}
	}

	private static void checkTraitRevision(Map<String, Object> context) {
		Object revision = context.get(TRAIT_REVISION_KEY);
		if (!(revision instanceof String text) || ActorValueFormats.normalize(ValueFormat.UUIDV7, text, 36).isEmpty()) {
			throw invalidContext(TRAIT_REVISION_KEY + " must be a UUIDv7");
		}
	}

	private void requireString(String key, ValueFormat format, Map<String, Object> context, ActorRules rules) {
		Object value = context.get(key);
		if (!(value instanceof String text)) {
			throw invalidContext(key + " is required");
		}
		context.put(key, normalizeString(format, key, text, rules));
	}

	private String normalizeString(ValueFormat format, String key, String value, ActorRules rules) {
		int maxLength = acquisitionLength(rules, key).orElse(properties.maxStringLength());
		return ActorValueFormats.normalize(format, value, maxLength)
			.orElseThrow(() -> invalidContext(key + " is not a valid " + format.name().toLowerCase(Locale.ROOT)
				+ " value"));
	}

	private static Optional<Integer> acquisitionLength(ActorRules rules, String key) {
		if (rules == null) {
			return Optional.empty();
		}
		return rules.acquisition().stream().filter((dimension) -> dimension.key().equals(key))
			.map(Acquisition::maxLength).findFirst();
	}

	private static boolean isBoundedName(Object name) {
		return name instanceof String text && text.length() <= MAX_NAME_LENGTH && !text.isEmpty()
			&& ActorValueFormats.isText(text);
	}

	private static EventRejection invalidContext(String message) {
		return new EventRejection(RejectionCode.INVALID_ACTOR_CONTEXT, message);
	}
}
