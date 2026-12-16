package cc.fascinated.prism.analytics.pack.dto;

import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import java.util.List;

public record ProjectPackResponse(String type, String label, List<String> pages, List<PresetResponse> presets,
	List<EventResponse> events, List<MetricResponse> metrics) {

	public static ProjectPackResponse of(ProjectPack pack) {
		return new ProjectPackResponse(pack.type(), pack.label(), pack.pages(),
			pack.presets().entrySet().stream()
				.map((preset) -> new PresetResponse(preset.getKey(), preset.getValue().kind(),
					preset.getValue().label()))
				.toList(),
			pack.events().stream()
				.map((event) -> new EventResponse(event.name(), event.label(), event.layers(), event.entry())).toList(),
			pack.metrics().stream()
				.map((metric) -> new MetricResponse(metric.name(), metric.label(), metric.labels())).toList());
	}

	/**
	 * An actor preset the project's type offers.
	 *
	 * @param id the preset ID
	 * @param kind the actor kind the preset creates
	 * @param label the display name of the kind
	 */
	public record PresetResponse(String id, String kind, String label) {
	}

	public record EventResponse(String name, String label, List<ProjectPack.EventLayer> layers, boolean entry) {
	}

	public record MetricResponse(String name, String label, List<String> labels) {
	}
}
