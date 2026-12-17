package cc.fascinated.prism.analytics.pack.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;

/**
 * The {@code pack.json} manifest of a project type, before its presets are read from disk.
 *
 * @param type the project type slug
 * @param label the display name of the type
 * @param pageIds the curated page IDs the type registers
 * @param pages the curated page IDs the type enables
 * @param presets the preset IDs, each read from {@code presets/<id>.json}
 * @param defaultPresets the preset IDs enabled on every new project of the type, a subset of {@code presets}
 * @param layerNames the event names each reporting layer may send, keyed by layer slug
 * @param events the event catalogue
 * @param metrics the metric catalogue
 * @param sessionTopology the id of the session topology the type declares
 * @param managedKeys the keys whose values must name registered entities
 */
@JsonIgnoreProperties(ignoreUnknown = false)
public record PackManifest(String type, String label, List<String> pageIds, List<String> pages, List<String> presets,
	List<String> defaultPresets,
	Map<String, List<String>> layerNames, List<ProjectPack.EventDescriptor> events,
	List<ProjectPack.MetricDescriptor> metrics, String sessionTopology, List<ProjectPack.ManagedKey> managedKeys) {
}
