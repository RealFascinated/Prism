package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.common.validation.DomainNames;
import cc.fascinated.prism.common.validation.TextFormats;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.ActivityWindow;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Acquisition;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Identity;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.actor.service.ActorRulesValidator;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventField;
import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Applies what a pack and an actor kind declare to one event: the catalogue's fields and layers, the kind's identity
 * and required context, the stream keys and bounds of lifecycle events, the event's property schema and the reserved
 * trait snapshot. Every name and bound comes from the pack or preset, so a new kind needs no change here.
 * <p>
 * Events that the catalogue does not describe are only checked against the kind they name, so custom events keep
 * working in every project.
 */
@Component
public class ActorContextValidator {

	public static final String LAYER_KEY = "layer";
	public static final String TRAIT_REVISION_KEY = "trait_revision";

	/** Reads event properties into JSON so the event's schema can check them. */
	private static final JsonMapper PROPERTY_MAPPER = JsonMapper.builder().build();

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
		checkPropertySchema(eventName, normalized, batch);
		if (ActorRulesValidator.RESERVED_TRAITS_EVENT.equals(eventName)) {
			checkTraitRevision(normalized);
		}
		return normalized;
	}

	/**
	 * Refuses keys that a pack declares for other events, refuses the keys the event enriches itself, and normalises the
	 * fields this event declares. A DNS field whose value is not a host name is removed rather than refused: a host is an
	 * optional label, so a bad one must not lose the event it came with.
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
		for (String key : descriptor.enriched()) {
			if (context.get(key) != null) {
				throw invalidContext(key + " is set by Prism and cannot be sent");
			}
		}
		for (EventField field : descriptor.fields()) {
			Object value = context.get(field.key());
			if (value == null) {
				continue;
			}
			if (!(value instanceof String text)) {
				throw invalidContext(field.key() + " must be a string");
			}
			if (field.format() == ValueFormat.DNS && DomainNames.normalize(text).isEmpty()) {
				context.remove(field.key());
				continue;
			}
			context.put(field.key(), normalizeString(field.format(), field.key(), text, field.values(), rules));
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
		Set<String> allowed = Set.copyOf(descriptor.layers());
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
			normalizeString(identity.format(), "actor_id", actorId, List.of(), rules);
			return;
		}
		requireString(identity.field(), identity.format(), context, rules);
	}

	private void checkRequired(ActorRules rules, Map<String, Object> context) {
		for (Map.Entry<String, ValueFormat> required : rules.required().entrySet()) {
			requireString(required.getKey(), required.getValue(), context, rules);
		}
	}

	/**
	 * Checks the stream keys of every lifecycle stream the event belongs to: the partition names, the reconnect grace of a
	 * join and the activity window of a heartbeat or quit.
	 */
	private static void checkStreams(String eventName, ActorRules rules, Map<String, Object> context) {
		for (Stream stream : rules.streams()) {
			StreamKeys keys = stream.keys();
			if (eventName.equals(stream.join())) {
				checkGrace(keys, context);
				checkOptionalName(keys.partitionTo(), keys.maxNameLength(), context);
			}
			if (eventName.equals(stream.switchEvent())) {
				checkOptionalName(keys.partitionTo(), keys.maxNameLength(), context);
				checkOptionalName(keys.partitionFrom(), keys.maxNameLength(), context);
			}
			if (eventName.equals(stream.quit())) {
				checkOptionalName(keys.partitionFrom(), keys.maxNameLength(), context);
			}
			boolean reportsActivity = eventName.equals(stream.heartbeat()) || eventName.equals(stream.quit());
			if (reportsActivity && keys.activity() != null) {
				checkActivityWindow(keys.activity(), context);
			}
		}
	}

	/**
	 * Checks the event against the property schema its pack declares, if any, so the pack's own rules decide which
	 * properties are required and how long or typed they may be.
	 */
	private static void checkPropertySchema(String eventName, Map<String, Object> context, ActorBatchContext batch) {
		Schema schema = batch.propertySchemas().get(eventName);
		if (schema == null) {
			return;
		}
		List<Error> errors = schema.validate(PROPERTY_MAPPER.valueToTree(context));
		if (!errors.isEmpty()) {
			Error first = errors.stream().min(Comparator.comparing((error) -> error.getInstanceLocation().toString()))
				.orElseThrow();
			throw invalidContext(eventName + ": " + first.getMessage());
		}
	}

	private static void checkGrace(StreamKeys keys, Map<String, Object> context) {
		if (keys.grace() == null) {
			return;
		}
		Object grace = context.get(keys.grace());
		if (grace == null) {
			return;
		}
		if (!(grace instanceof Long millis) || millis < 0 || millis > keys.maxGraceMillis()) {
			throw invalidContext(keys.grace() + " must be a whole number from 0 to " + keys.maxGraceMillis());
		}
	}

	private static void checkOptionalName(String key, int maxLength, Map<String, Object> context) {
		if (key == null) {
			return;
		}
		Object name = context.get(key);
		if (name != null && !isBoundedName(name, maxLength)) {
			throw invalidContext(key + " must be 1 to " + maxLength + " characters");
		}
	}

	/**
	 * Requires the active and window durations of a backend report, with {@code 0 <= active <= window <= max}.
	 */
	private static void checkActivityWindow(ActivityWindow window, Map<String, Object> context) {
		Object active = context.get(window.activeKey());
		Object windowMillis = context.get(window.windowKey());
		boolean valid = active instanceof Long activeMillis && windowMillis instanceof Long coveredMillis
			&& activeMillis >= 0 && activeMillis <= coveredMillis && coveredMillis <= window.maxWindowMillis();
		if (!valid) {
			throw new EventRejection(RejectionCode.INVALID_ACTIVITY_WINDOW, window.activeKey() + " and "
				+ window.windowKey() + " must be whole numbers with 0 <= " + window.activeKey() + " <= "
				+ window.windowKey() + " <= " + window.maxWindowMillis());
		}
	}

	private static void checkTraitRevision(Map<String, Object> context) {
		Object revision = context.get(TRAIT_REVISION_KEY);
		if (!(revision instanceof String text) || ActorValueFormats.normalize(ValueFormat.UUIDV7, text, 36, List.of()).isEmpty()) {
			throw invalidContext(TRAIT_REVISION_KEY + " must be a UUIDv7");
		}
	}

	private void requireString(String key, ValueFormat format, Map<String, Object> context, ActorRules rules) {
		Object value = context.get(key);
		if (!(value instanceof String text)) {
			throw invalidContext(key + " is required");
		}
		context.put(key, normalizeString(format, key, text, List.of(), rules));
	}

	/**
	 * Normalises a client value against its declared format, refusing one that does not have it.
	 *
	 * @param format the declared format
	 * @param key the property key, named in the rejection
	 * @param value the raw value
	 * @param values the accepted values of an ENUM format; empty for every other format
	 * @param rules the preset that declares an acquisition length for the key, or {@code null}
	 * @return the normalised value
	 */
	private String normalizeString(ValueFormat format, String key, String value, List<String> values,
		ActorRules rules) {
		int maxLength = acquisitionLength(rules, key).orElse(properties.maxStringLength());
		return ActorValueFormats.normalize(format, value, maxLength, values)
			.orElseThrow(() -> invalidContext(format == ValueFormat.ENUM
				? key + " must be one of " + String.join(", ", values)
				: key + " is not a valid " + format.name().toLowerCase(Locale.ROOT) + " value"));
	}

	private static Optional<Integer> acquisitionLength(ActorRules rules, String key) {
		if (rules == null) {
			return Optional.empty();
		}
		return rules.acquisition().stream().filter((dimension) -> dimension.key().equals(key))
			.map(Acquisition::maxLength).findFirst();
	}

	private static boolean isBoundedName(Object name, int maxLength) {
		return name instanceof String text && text.length() <= maxLength && !text.isEmpty()
			&& TextFormats.isUsableText(text);
	}

	private static EventRejection invalidContext(String message) {
		return new EventRejection(RejectionCode.INVALID_ACTOR_CONTEXT, message);
	}
}
