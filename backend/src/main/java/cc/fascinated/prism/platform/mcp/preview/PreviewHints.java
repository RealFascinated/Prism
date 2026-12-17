package cc.fascinated.prism.platform.mcp.preview;

import cc.fascinated.prism.analytics.metrics.dto.MetricLabelsResponse;
import cc.fascinated.prism.analytics.metrics.dto.MetricLabelKey;
import cc.fascinated.prism.analytics.metrics.dto.MetricResponse;
import cc.fascinated.prism.analytics.metrics.service.MetricCatalogService;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryCompiler;
import cc.fascinated.prism.analytics.registry.config.RegistryProperties;
import cc.fascinated.prism.analytics.registry.dto.EventNameResponse;
import cc.fascinated.prism.analytics.registry.dto.PropertyResponse;
import cc.fascinated.prism.analytics.registry.service.PropertyRegistryService;
import cc.fascinated.prism.common.text.EditDistance;
import cc.fascinated.prism.platform.mcp.support.DashboardOutlines;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Explains why a panel query came back empty, from what the registry knows about the project: an event name that was
 * never seen, a property the event does not have, or an event that has not been seen in the time range.
 */
@Component
public class PreviewHints {

	private static final int MAX_HINTS = 5;
	private static final int MAX_NAMES_SHOWN = 5;
	private static final int MAX_PROPERTIES_SHOWN = 10;
	private static final Set<String> BUILT_IN_FIELDS = Set.of(QueryCompiler.ACTOR_FIELD, QueryCompiler.EVENT_FIELD);

	private final PropertyRegistryService registryService;
	private final RegistryProperties registryProperties;
	private final MetricCatalogService metricCatalogService;

	public PreviewHints(PropertyRegistryService registryService, RegistryProperties registryProperties,
		MetricCatalogService metricCatalogService) {
		this.registryService = registryService;
		this.registryProperties = registryProperties;
		this.metricCatalogService = metricCatalogService;
	}

	/**
	 * Builds the hints for a query that returned no data.
	 *
	 * @param userId the caller
	 * @param projectId the project
	 * @param query the panel query
	 * @param from start of the range that was queried
	 * @param to end of the range that was queried
	 * @return up to five hints, empty when the query reads the usage counters
	 */
	public List<String> forEmptyResult(UUID userId, UUID projectId, JsonNode query, Instant from, Instant to) {
		if ("usage".equals(query.path("source").asString())) {
			return List.of();
		}
		if ("metrics".equals(query.path("source").asString())) {
			return forEmptyMetric(userId, projectId, query, from, to);
		}
		if ("actors".equals(query.path("source").asString())) {
			return List.of("The actors source answers from the kind's built history. Check coverage.status in the result: "
				+ "`building` means the history is not complete, so there are no values yet; read the `actors` guide topic "
				+ "for the family, stream and interval each metric needs.");
		}
		List<String> hints = new ArrayList<>();
		String eventName = DashboardOutlines.event(query);
		if (eventName == null) {
			hints.add("The events come from an event_name filter that is not an exact match. Check the value against "
				+ "list_event_names.");
			return hints;
		}
		List<EventNameResponse> names = registryService.listEventNames(userId, projectId, null,
			registryProperties.maxLimit());
		EventNameResponse known = names.stream().filter((name) -> name.name().equals(eventName)).findFirst()
			.orElse(null);
		if (known == null) {
			hints.add(unknownEvent(eventName, names));
			return hints;
		}
		if (known.lastSeen().isBefore(from)) {
			hints.add("The event " + eventName + " was last seen at " + known.lastSeen() + ", before the range starts at "
				+ from + ". Try a longer range.");
		} else {
			hints.add("The event " + eventName + " exists (last seen " + known.lastSeen() + "), but nothing matched "
				+ from + " to " + to + ". Check the filters and the range.");
		}
		hints.addAll(missingProperties(userId, projectId, eventName, query));
		return hints.stream().limit(MAX_HINTS).toList();
	}

	private List<String> forEmptyMetric(UUID userId, UUID projectId, JsonNode query, Instant from, Instant to) {
		String metricName = query.path("metric").asString();
		List<MetricResponse> metrics = metricCatalogService.listMetrics(userId, projectId, null, registryProperties.maxLimit());
		MetricResponse known = metrics.stream().filter((metric) -> metric.name().equals(metricName)).findFirst()
			.orElse(null);
		if (known == null) {
			if (metrics.isEmpty()) {
				return List.of("This project has no metrics yet. Metrics appear after a client flushes its first "
					+ "batch.");
			}
			List<String> closest = metrics.stream().map(MetricResponse::name)
				.sorted(Comparator.comparingInt((name) -> EditDistance.between(name, metricName)))
				.limit(MAX_NAMES_SHOWN).toList();
			return List.of("No metric named " + metricName + " has been seen. Closest names: "
				+ String.join(", ", closest) + ".");
		}
		List<String> hints = new ArrayList<>();
		if (known.lastSeen().isBefore(from)) {
			hints.add("The " + known.kind() + " metric " + metricName + " was last seen at " + known.lastSeen()
				+ ", before the range starts at " + from + ". Try a longer range.");
		} else {
			hints.add("The " + known.kind() + " metric " + metricName + " exists (last seen " + known.lastSeen()
				+ "), but nothing matched " + from + " to " + to + ". Check the label filters and the range.");
		}
		MetricLabelsResponse labels = metricCatalogService.listLabels(userId, projectId, metricName);
		Set<String> keys = labels.keys().stream().map(MetricLabelKey::key).collect(Collectors.toCollection(LinkedHashSet::new));
		for (String key : referencedProperties(query)) {
			if (!keys.contains(key)) {
				hints.add("The label " + key + " is not on " + metricName + ". Its labels: "
					+ (keys.isEmpty() ? "none" : keys.stream().limit(MAX_PROPERTIES_SHOWN).collect(Collectors.joining(", ")))
					+ ".");
			}
		}
		if (known.overflowing()) {
			hints.add("The metric is overflowing: label combinations past the series limit are in the "
				+ "__overflow__ series. Check get_metric_cardinality.");
		}
		return hints.stream().limit(MAX_HINTS).toList();
	}

	private static String unknownEvent(String eventName, List<EventNameResponse> names) {
		if (names.isEmpty()) {
			return "This project has no events yet. New events can take a few minutes to appear.";
		}
		List<String> closest = names.stream().map(EventNameResponse::name)
			.sorted(Comparator.comparingInt((name) -> EditDistance.between(name, eventName)))
			.limit(MAX_NAMES_SHOWN).toList();
		return "No event named " + eventName + " has been seen. Closest names: " + String.join(", ", closest)
			+ ". New events can take a few minutes to appear.";
	}

	private List<String> missingProperties(UUID userId, UUID projectId, String eventName, JsonNode query) {
		Set<String> known = registryService.listProperties(userId, projectId, eventName, registryProperties.maxLimit())
			.stream().map(PropertyResponse::key).collect(Collectors.toCollection(LinkedHashSet::new));
		if (known.isEmpty()) {
			return List.of();
		}
		List<String> hints = new ArrayList<>();
		for (String key : referencedProperties(query)) {
			if (!known.contains(key)) {
				hints.add("The property " + key + " has not been seen on " + eventName + ". Its properties: "
					+ known.stream().limit(MAX_PROPERTIES_SHOWN).collect(Collectors.joining(", ")) + ".");
			}
		}
		return hints;
	}

	private static Set<String> referencedProperties(JsonNode query) {
		Set<String> keys = new LinkedHashSet<>();
		add(keys, query.path("property"));
		query.path("group_by").forEach((field) -> add(keys, field));
		query.path("filters").forEach((filter) -> add(keys, filter.path("property")));
		query.path("metrics").forEach((metric) -> add(keys, metric.path("property")));
		return keys;
	}

	private static void add(Set<String> keys, JsonNode key) {
		if (key.isString() && !BUILT_IN_FIELDS.contains(key.asString())) {
			keys.add(key.asString());
		}
	}
}
