package cc.fascinated.prism.analytics.pack.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Map;

/**
 * The {@code pack.json} manifest of a project type, before its presets are read from disk.
 *
 * @param type the project type slug
 * @param label the display name of the type
 * @param pages the curated page IDs the type enables
 * @param presets the preset IDs, each read from {@code presets/<id>.json}
 * @param layerNames the event names each reporting layer may send
 * @param events the event catalogue
 * @param metrics the metric catalogue
 */
@JsonIgnoreProperties(ignoreUnknown = false)
public record PackManifest(String type, String label, List<String> pages, List<String> presets,
	Map<ProjectPack.EventLayer, List<String>> layerNames, List<ProjectPack.EventDescriptor> events,
	List<ProjectPack.MetricDescriptor> metrics) {
}
