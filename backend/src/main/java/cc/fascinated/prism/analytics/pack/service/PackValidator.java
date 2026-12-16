package cc.fascinated.prism.analytics.pack.service;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorRulesValidator;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventField;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventLayer;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.MetricDescriptor;
import cc.fascinated.prism.common.validation.MetricNames;
import cc.fascinated.prism.common.validation.PropertyKeys;
import cc.fascinated.prism.common.validation.Slug;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks a project pack before the registry serves it. Every reference a pack makes (pages, layers, events, presets,
 * metric labels, acquisition keys) is resolved here once, so a broken pack stops the application from starting instead
 * of failing in a request.
 */
public final class PackValidator {

	private static final int MAX_LABEL_LENGTH = 64;
	private static final int MAX_NAME_LENGTH = 128;
	private static final Set<String> KNOWN_PAGE_IDS = Set.of("network", "players", "domains", "retention", "servers",
		"server-detail", "votes");

	/**
	 * Validates a whole pack and throws on the first problem.
	 *
	 * @param pack the pack to check
	 * @throws IllegalArgumentException when the pack breaks a rule, with the rule in the message
	 */
	public static void validate(ProjectPack pack) {
		if (pack.type() == null || !pack.type().matches(Slug.PATTERN) || pack.type().length() > Slug.MAX_LENGTH) {
			throw reject("type must be a slug");
		}
		if (pack.label() == null || pack.label().isBlank() || pack.label().length() > MAX_LABEL_LENGTH) {
			throw reject("label must be 1 to " + MAX_LABEL_LENGTH + " characters");
		}
		validatePages(pack.pages());
		validateEvents(pack);
		validateMetrics(pack.metrics());
		validatePresets(pack);
	}

	private static void validatePages(List<String> pages) {
		Set<String> seen = new HashSet<>();
		for (String page : pages) {
			if (!KNOWN_PAGE_IDS.contains(page)) {
				throw reject("page " + page + " is not a known page");
			}
			if (!seen.add(page)) {
				throw reject("page " + page + " is listed twice");
			}
		}
	}

	private static void validateEvents(ProjectPack pack) {
		Set<String> seenNames = new HashSet<>();
		int entryCount = 0;
		for (EventDescriptor event : pack.events()) {
			if (!MetricNames.isValid(event.name(), MAX_NAME_LENGTH)) {
				throw reject("event name " + event.name() + " is not valid");
			}
			if (!seenNames.add(event.name())) {
				throw reject("event " + event.name() + " is declared twice");
			}
			validateLayers(event, pack.layerNames());
			if (event.entry()) {
				entryCount++;
			}
			validateFields(event.fields());
		}
		if (entryCount > 1) {
			throw reject("a pack has at most one entry event");
		}
	}

	private static void validateLayers(EventDescriptor event, Map<EventLayer, List<String>> layerNames) {
		if (event.layers() == null || event.layers().isEmpty()) {
			throw reject("event " + event.name() + " needs at least one layer");
		}
		Set<EventLayer> seen = new HashSet<>();
		for (EventLayer layer : event.layers()) {
			if (!seen.add(layer)) {
				throw reject("event " + event.name() + " lists layer " + layer + " twice");
			}
			List<String> allowedNames = layerNames.get(layer);
			if (allowedNames == null || allowedNames.stream().noneMatch((allowed) -> namesMatch(allowed, event.name()))) {
				throw reject("layer " + layer + " may not report event " + event.name());
			}
		}
	}

	/**
	 * Whether a layer's allowed name matches an event: an exact name, or a prefix when it ends in a dot.
	 */
	private static boolean namesMatch(String allowed, String eventName) {
		return allowed.endsWith(".") ? eventName.startsWith(allowed) : eventName.equals(allowed);
	}

	private static void validateFields(List<EventField> fields) {
		Set<String> seen = new HashSet<>();
		for (EventField field : fields) {
			if (!PropertyKeys.isValid(field.key(), ActorRulesValidator.MAX_KEY_LENGTH)) {
				throw reject("field " + field.key() + " is not a valid property key");
			}
			if (field.format() == null) {
				throw reject("field " + field.key() + " needs a format");
			}
			if (!seen.add(field.key())) {
				throw reject("field " + field.key() + " is declared twice on one event");
			}
		}
	}

	private static void validateMetrics(List<MetricDescriptor> metrics) {
		Set<String> seenNames = new HashSet<>();
		for (MetricDescriptor metric : metrics) {
			if (!MetricNames.isValid(metric.name(), MAX_NAME_LENGTH)) {
				throw reject("metric name " + metric.name() + " is not valid");
			}
			if (!seenNames.add(metric.name())) {
				throw reject("metric " + metric.name() + " is declared twice");
			}
			Set<String> seenLabels = new HashSet<>();
			for (String label : metric.labels()) {
				if (!PropertyKeys.isValid(label, ActorRulesValidator.MAX_KEY_LENGTH)) {
					throw reject("metric label " + label + " is not a valid property key");
				}
				if (!seenLabels.add(label)) {
					throw reject("metric " + metric.name() + " lists label " + label + " twice");
				}
			}
		}
	}

	private static void validatePresets(ProjectPack pack) {
		Map<String, EventDescriptor> eventsByName = new HashMap<>();
		for (EventDescriptor event : pack.events()) {
			eventsByName.put(event.name(), event);
		}
		Set<String> seenKinds = new HashSet<>();
		for (Map.Entry<String, ActorRules> preset : pack.presets().entrySet()) {
			ActorRules rules = preset.getValue();
			try {
				ActorRulesValidator.validate(rules, eventsByName);
			} catch (IllegalArgumentException exception) {
				throw reject("preset " + preset.getKey() + ": " + exception.getMessage());
			}
			if (!seenKinds.add(rules.kind())) {
				throw reject("kind " + rules.kind() + " is used by two presets");
			}
		}
	}

	private static IllegalArgumentException reject(String rule) {
		return new IllegalArgumentException(rule);
	}
}
