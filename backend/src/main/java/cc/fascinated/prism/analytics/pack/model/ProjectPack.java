package cc.fascinated.prism.analytics.pack.model;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.networknt.schema.Schema;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * A project type as loaded from its classpath folder: its curated pages, its actor presets, and the catalogue of events
 * and metrics its curated pages may describe. Immutable once loaded; a pack declares names and never creates observed
 * data.
 *
 * @param type the project type slug, equal to the folder name
 * @param label the display name of the type
 * @param pages the curated page IDs the type enables
 * @param presets the actor presets by preset ID, in the order the manifest lists them
 * @param layerNames the event names each reporting layer may send, as exact names or prefixes ending in a dot
 * @param events the event catalogue
 * @param metrics the metric catalogue
 * @param propertySchemas the compiled JSON Schema of each event that declares one, keyed by event name
 */
public record ProjectPack(String type, String label, List<String> pages, Map<String, ActorRules> presets,
	Map<EventLayer, List<String>> layerNames, List<EventDescriptor> events, List<MetricDescriptor> metrics,
	Map<String, Schema> propertySchemas) {

	/**
	 * The layer that reported an event.
	 */
	public enum EventLayer {
		PROXY,
		DIRECT,
		BACKEND,
		WEB
	}

	/**
	 * An event the pack describes.
	 *
	 * @param name the event name
	 * @param label the display name
	 * @param layers the layers that may send the event
	 * @param entry whether the event is the player's entry into the network; at most one event per pack is
	 * @param fields the optional fields the event may carry
	 * @param schema a JSON Schema (draft 2020-12) the event's properties must satisfy, or {@code null} for none
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record EventDescriptor(String name, String label, List<EventLayer> layers, boolean entry,
		List<EventField> fields, JsonNode schema) {
	}

	/**
	 * A field an event may carry.
	 *
	 * @param key the property key
	 * @param format the format of the value
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record EventField(String key, ValueFormat format) {
	}

	/**
	 * A metric the pack describes.
	 *
	 * @param name the metric name
	 * @param label the display name
	 * @param labels the label keys the metric is reported with
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record MetricDescriptor(String name, String label, List<String> labels) {
	}
}
