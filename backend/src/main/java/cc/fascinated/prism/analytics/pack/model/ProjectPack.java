package cc.fascinated.prism.analytics.pack.model;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.model.ValueFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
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
 * @param pageIds the curated page IDs the type registers, which {@code pages} must draw from
 * @param pages the curated page IDs the type enables
 * @param presets the actor presets by preset ID, in the order the manifest lists them
 * @param layerNames the event names each reporting layer may send, as exact names or prefixes ending in a dot, keyed by
 *                   layer slug
 * @param events the event catalogue
 * @param metrics the metric catalogue
 * @param propertySchemas the compiled JSON Schema of each event that declares one, keyed by event name
 * @param sessionTopology the id of the session topology that publishes the type's actor sessions
 * @param managedKeys the event properties and metric labels whose values must name registered entities
 * @param defaultPresets the preset IDs every new project of the type enables at creation, in the order listed
 */
public record ProjectPack(String type, String label, List<String> pageIds, List<String> pages,
	Map<String, ActorRules> presets, Map<String, List<String>> layerNames, List<EventDescriptor> events,
	List<MetricDescriptor> metrics, Map<String, Schema> propertySchemas, String sessionTopology,
	List<ManagedKey> managedKeys, List<String> defaultPresets) {

	/**
	 * Treats a manifest without a {@code managedKeys} or {@code defaultPresets} list as declaring none.
	 */
	public ProjectPack {
		managedKeys = managedKeys == null ? List.of() : managedKeys;
		defaultPresets = defaultPresets == null ? List.of() : defaultPresets;
	}

	/**
	 * An event the pack describes.
	 *
	 * @param name the event name
	 * @param label the display name
	 * @param layers the layer slugs that may send the event
	 * @param firstActivity whether the event is the first thing an actor is seen doing in the project; at most one event
	 *                      per pack is
	 * @param fields the optional fields the event may carry
	 * @param enriched the keys Prism fills in on this event itself, which a client may never send
	 * @param transientFields the top-level SECRET fields the event may carry only to be read at ingest and never stored
	 * @param schema a JSON Schema (draft 2020-12) the event's properties must satisfy, or {@code null} for none
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record EventDescriptor(String name, String label, List<String> layers, boolean firstActivity,
		List<EventField> fields, List<String> enriched, @JsonProperty("transient") List<String> transientFields,
		JsonNode schema) {

		/**
		 * Treats a manifest without a {@code transient} list as declaring none.
		 */
		public EventDescriptor {
			transientFields = transientFields == null ? List.of() : transientFields;
		}
	}

	/**
	 * A field an event may carry.
	 *
	 * @param key the property key
	 * @param format the format of the value
	 * @param values the accepted values, exact match, present only with {@link ValueFormat#ENUM}
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record EventField(String key, ValueFormat format, List<String> values) {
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

	/**
	 * A key whose values must name entities the project has registered, such as a server label.
	 *
	 * @param key the event property and metric label name
	 * @param registry the ID of the registry that decides which values are registered; a registry may drop an unregistered
	 *                 value from its event instead of rejecting the event
	 * @param owner the event property that must hold the ID of the entity's owner, such as the server that reports a vote
	 *              site, or {@code null} when the value has no owner to check
	 */
	@JsonIgnoreProperties(ignoreUnknown = false)
	public record ManagedKey(String key, String registry, String owner) {
	}
}
