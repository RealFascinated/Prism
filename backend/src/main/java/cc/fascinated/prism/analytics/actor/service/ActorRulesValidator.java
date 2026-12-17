package cc.fascinated.prism.analytics.actor.service;

import cc.fascinated.prism.analytics.actor.model.ActorKindNames;
import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ActorRules.ActivityWindow;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Acquisition;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Mode;
import cc.fascinated.prism.analytics.actor.model.ActorRules.Stream;
import cc.fascinated.prism.analytics.actor.model.ActorRules.StreamKeys;
import cc.fascinated.prism.analytics.actor.model.EnumValues;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventField;
import cc.fascinated.prism.common.validation.Identifier;
import cc.fascinated.prism.common.validation.PropertyKeys;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Checks one actor preset against the event catalogue of its pack. A preset may only name events the pack declares, in
 * the streams and layers they are declared for, so a broken reference fails at startup rather than during ingest.
 */
public final class ActorRulesValidator {

	/** The reserved event that carries an actor's trait snapshot; it is never activity or lifecycle. */
	public static final String RESERVED_TRAITS_EVENT = "prism.actor_traits";
	public static final int MAX_KEY_LENGTH = 64;

	private static final int MAX_LABEL_LENGTH = 64;
	private static final int MAX_ACTIVITY_EVENTS = 64;
	private static final int MAX_ACQUISITION_DIMENSIONS = 4;
	private static final int MAX_ACQUISITION_LENGTH = 256;
	private static final int MAX_GRACE_SECONDS = 3600;
	private static final int MAX_STREAM_NAME_LENGTH = 256;
	private static final long MAX_STREAM_MILLIS = 86_400_000L;
	private static final int MAX_INACTIVITY_SECONDS = 86400;
	private static final Set<ValueFormat> SCALAR_FORMATS = Set.of(ValueFormat.DNS, ValueFormat.PRINTABLE,
		ValueFormat.ISO_ALPHA2, ValueFormat.ENUM, ValueFormat.TEXT, ValueFormat.UUIDV7);

	/**
	 * Validates a preset and throws on the first problem.
	 *
	 * @param rules the preset to check
	 * @param eventsByName the event catalogue of the pack the preset belongs to
	 * @throws IllegalArgumentException when the preset breaks a rule, with the rule in the message
	 */
	public static void validate(ActorRules rules, Map<String, EventDescriptor> eventsByName) {
		if (rules.version() != 1) {
			throw reject("version must be 1");
		}
		if (!ActorKindNames.isWellFormed(rules.kind())) {
			throw reject("kind must match " + Identifier.PATTERN);
		}
		requireLabel(rules.label());
		if (rules.keyKinds() == null || rules.keyKinds().isEmpty()) {
			throw reject("keyKinds must name at least one key kind");
		}
		validateIdentity(rules);
		validateRequired(rules);
		if (rules.mode() == null) {
			throw reject("mode is required");
		}
		validateMode(rules);
		validateActivity(rules, eventsByName);
		validateAcquisition(rules, eventsByName);
		validateSplits(rules);
	}

	private static void validateIdentity(ActorRules rules) {
		if (rules.identity() == null) {
			throw reject("identity is required");
		}
		requireKey(rules.identity().field(), "identity field");
		ValueFormat format = rules.identity().format();
		if (format != ValueFormat.CANONICAL_UUID && format != ValueFormat.TEXT) {
			throw reject("identity format must be CANONICAL_UUID or TEXT");
		}
	}

	private static void validateRequired(ActorRules rules) {
		if (rules.required() == null) {
			throw reject("required is required; use an empty object when none");
		}
		for (Map.Entry<String, ValueFormat> entry : rules.required().entrySet()) {
			requireKey(entry.getKey(), "required key");
			if (entry.getValue() == null) {
				throw reject("required key " + entry.getKey() + " needs a format");
			}
			if (entry.getKey().equals(rules.identity().field())) {
				throw reject("required key " + entry.getKey() + " duplicates the identity field");
			}
			if (entry.getValue() == ValueFormat.ENUM) {
				throw reject("required key " + entry.getKey() + " cannot use ENUM; declare it as an acquisition or event field");
			}
		}
		if (rules.partition() != null && !rules.required().containsKey(rules.partition())) {
			throw reject("partition must be one of the required keys");
		}
	}

	private static void validateMode(ActorRules rules) {
		if (rules.streams() == null) {
			throw reject("streams is required; use an empty list when none");
		}
		if (rules.mode() == Mode.NONE) {
			if (!rules.streams().isEmpty() || rules.inactivitySeconds() != null) {
				throw reject("mode NONE takes no streams and no inactivitySeconds");
			}
			return;
		}
		if (rules.mode() == Mode.INACTIVITY) {
			if (!rules.streams().isEmpty()) {
				throw reject("mode INACTIVITY takes no streams");
			}
			Integer seconds = rules.inactivitySeconds();
			if (seconds == null || seconds < 1 || seconds > MAX_INACTIVITY_SECONDS) {
				throw reject("inactivitySeconds must be between 1 and " + MAX_INACTIVITY_SECONDS);
			}
			return;
		}
		if (rules.inactivitySeconds() != null) {
			throw reject("mode LIFECYCLE takes no inactivitySeconds");
		}
		if (rules.streams().isEmpty()) {
			throw reject("mode LIFECYCLE needs at least one stream");
		}
	}

	private static void validateActivity(ActorRules rules, Map<String, EventDescriptor> eventsByName) {
		if (rules.activity() == null || rules.activity().size() > MAX_ACTIVITY_EVENTS) {
			throw reject("activity must list at most " + MAX_ACTIVITY_EVENTS + " events");
		}
		Set<String> seen = new HashSet<>();
		for (String eventName : rules.activity()) {
			requireDeclaredEvent(eventName, eventsByName);
			if (!seen.add(eventName)) {
				throw reject("activity lists " + eventName + " twice");
			}
		}
		if (rules.streams() == null) {
			return;
		}
		Set<String> seenStreams = new HashSet<>();
		for (Stream stream : rules.streams()) {
			validateStream(stream, eventsByName, seenStreams);
		}
	}

	private static void validateStream(Stream stream, Map<String, EventDescriptor> eventsByName,
		Set<String> seenStreams) {
		if (!Identifier.isWellFormed(stream.id()) || !seenStreams.add(stream.id())) {
			throw reject("each stream needs a unique id matching " + Identifier.PATTERN);
		}
		validateStreamLayers(stream, eventsByName);
		if (stream.graceSeconds() < 1 || stream.graceSeconds() > MAX_GRACE_SECONDS) {
			throw reject("graceSeconds must be between 1 and " + MAX_GRACE_SECONDS);
		}
		validateStreamKeys(stream.keys());
		requireStreamEvent(stream, stream.join(), eventsByName);
		requireStreamEvent(stream, stream.heartbeat(), eventsByName);
		requireStreamEvent(stream, stream.quit(), eventsByName);
		if (stream.switchEvent() != null) {
			if (!stream.movesPartition()) {
				throw reject("only a stream with movesPartition may name a switchEvent");
			}
			requireStreamEvent(stream, stream.switchEvent(), eventsByName);
		}
	}

	private static void validateStreamLayers(Stream stream, Map<String, EventDescriptor> eventsByName) {
		if (stream.layers() == null || stream.layers().isEmpty()) {
			throw reject("stream " + stream.id() + " needs at least one layer");
		}
		Set<String> seen = new HashSet<>();
		for (String layer : stream.layers()) {
			if (!Identifier.isWellFormed(layer) || !seen.add(layer)) {
				throw reject("stream " + stream.id() + " lists layer " + layer + " invalidly");
			}
		}
	}

	private static void validateStreamKeys(StreamKeys keys) {
		if (keys == null) {
			throw reject("keys is required on each stream");
		}
		if (keys.partitionTo() != null) {
			requireKey(keys.partitionTo(), "partitionTo key");
		}
		if (keys.partitionFrom() != null) {
			requireKey(keys.partitionFrom(), "partitionFrom key");
		}
		if (keys.maxNameLength() < 1 || keys.maxNameLength() > MAX_STREAM_NAME_LENGTH) {
			throw reject("maxNameLength must be between 1 and " + MAX_STREAM_NAME_LENGTH);
		}
		if (keys.grace() != null) {
			requireKey(keys.grace(), "grace key");
		}
		if (keys.maxGraceMillis() < 0 || keys.maxGraceMillis() > MAX_STREAM_MILLIS) {
			throw reject("maxGraceMillis must be between 0 and " + MAX_STREAM_MILLIS);
		}
		if (keys.activity() != null) {
			validateActivityWindow(keys.activity());
		}
	}

	private static void validateActivityWindow(ActivityWindow window) {
		requireKey(window.activeKey(), "activeKey");
		requireKey(window.windowKey(), "windowKey");
		if (window.maxWindowMillis() < 0 || window.maxWindowMillis() > MAX_STREAM_MILLIS) {
			throw reject("maxWindowMillis must be between 0 and " + MAX_STREAM_MILLIS);
		}
	}

	private static void validateAcquisition(ActorRules rules, Map<String, EventDescriptor> eventsByName) {
		if (rules.acquisition() == null || rules.acquisition().size() > MAX_ACQUISITION_DIMENSIONS) {
			throw reject("acquisition must list at most " + MAX_ACQUISITION_DIMENSIONS + " dimensions");
		}
		Set<String> seen = new HashSet<>();
		for (Acquisition dimension : rules.acquisition()) {
			requireKey(dimension.key(), "acquisition key");
			if (!seen.add(dimension.key())) {
				throw reject("acquisition lists " + dimension.key() + " twice");
			}
			if (!SCALAR_FORMATS.contains(dimension.format())) {
				throw reject("acquisition " + dimension.key() + " needs a scalar format");
			}
			if (dimension.maxLength() < 1 || dimension.maxLength() > MAX_ACQUISITION_LENGTH) {
				throw reject("acquisition " + dimension.key() + " maxLength must be between 1 and "
					+ MAX_ACQUISITION_LENGTH);
			}
			EnumValues.validate("acquisition " + dimension.key(), dimension.format(), dimension.values(),
				dimension.maxLength());
			if (dimension.event() != null && !eventsByName.containsKey(dimension.event())) {
				throw reject("acquisition " + dimension.key() + " names event " + dimension.event() + " which the pack does not declare");
			}
			if (!declaresField(dimension, eventsByName)) {
				throw reject("acquisition " + dimension.key() + " is not declared as a field of "
					+ (dimension.event() == null ? "any event" : dimension.event()) + " with the same format and values");
			}
		}
	}

	/**
	 * Checks the split allowlist: each entry is a declared acquisition dimension, listed once.
	 *
	 * @throws IllegalArgumentException when an entry is blank, repeated or not a declared acquisition dimension
	 */
	private static void validateSplits(ActorRules rules) {
		if (rules.splits() == null) {
			return;
		}
		Set<String> declared = rules.acquisition().stream().map(Acquisition::key).collect(Collectors.toSet());
		Set<String> seen = new HashSet<>();
		for (String split : rules.splits()) {
			if (!seen.add(split)) {
				throw reject("splits lists " + split + " twice");
			}
			if (!declared.contains(split)) {
				throw reject("splits names " + split + " which is not a declared acquisition dimension");
			}
		}
	}

	/**
	 * Whether the dimension's event (or, without one, some event) of the pack declares the dimension's key with the same
	 * format and, for ENUM, the same values. The event's own declaration is what ingest checks, so the two must agree.
	 */
	private static boolean declaresField(Acquisition dimension, Map<String, EventDescriptor> eventsByName) {
		for (EventDescriptor event : eventsByName.values()) {
			if (dimension.event() != null && !dimension.event().equals(event.name())) {
				continue;
			}
			for (EventField field : event.fields()) {
				if (field.key().equals(dimension.key()) && field.format() == dimension.format()
					&& sameValues(field, dimension)) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean sameValues(EventField field, Acquisition dimension) {
		if (field.format() != ValueFormat.ENUM) {
			return true;
		}
		return Set.copyOf(field.values()).equals(Set.copyOf(dimension.values()));
	}

	/**
	 * Requires the event to come from one of the stream's layers, so a stream reads only the reporters it is built for.
	 */
	private static void requireStreamEvent(Stream stream, String eventName, Map<String, EventDescriptor> eventsByName) {
		EventDescriptor event = requireDeclaredEvent(eventName, eventsByName);
		List<String> eventLayers = event.layers();
		boolean layerMatches = stream.layers().stream().anyMatch(eventLayers::contains);
		if (!layerMatches) {
			throw reject(eventName + " is not reported by the layer of the " + stream.id() + " stream");
		}
	}

	private static EventDescriptor requireDeclaredEvent(String eventName, Map<String, EventDescriptor> eventsByName) {
		if (eventName == null || RESERVED_TRAITS_EVENT.equals(eventName)) {
			throw reject("event " + eventName + " cannot be used as activity or lifecycle");
		}
		EventDescriptor event = eventsByName.get(eventName);
		if (event == null) {
			throw reject("event " + eventName + " is not in the pack's event catalogue");
		}
		return event;
	}

	private static void requireLabel(String label) {
		if (label == null || label.isBlank() || label.length() > MAX_LABEL_LENGTH) {
			throw reject("label must be 1 to " + MAX_LABEL_LENGTH + " characters");
		}
	}

	private static void requireKey(String key, String what) {
		if (!PropertyKeys.isValid(key, MAX_KEY_LENGTH)) {
			throw reject(what + " " + key + " is not a valid property key");
		}
	}

	private static IllegalArgumentException reject(String rule) {
		return new IllegalArgumentException(rule);
	}
}
