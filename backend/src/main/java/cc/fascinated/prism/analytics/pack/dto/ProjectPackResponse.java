package cc.fascinated.prism.analytics.pack.dto;

import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import java.util.List;

public record ProjectPackResponse(String type, String label, List<String> pages, List<PresetResponse> presets,
	List<PackEventResponse> events, List<PackMetricResponse> metrics) {

	public static ProjectPackResponse of(ProjectPack pack) {
		return new ProjectPackResponse(pack.type(), pack.label(), pack.pages(),
			pack.presets().entrySet().stream()
				.map((preset) -> new PresetResponse(preset.getKey(), preset.getValue().kind(),
					preset.getValue().label()))
				.toList(),
			pack.events().stream()
				.map((event) -> new PackEventResponse(event.name(), event.label(), event.layers(),
					event.firstActivity())).toList(),
			pack.metrics().stream()
				.map((metric) -> new PackMetricResponse(metric.name(), metric.label(), metric.labels())).toList());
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

	public record PackEventResponse(String name, String label, List<String> layers, boolean firstActivity) {
	}

	public record PackMetricResponse(String name, String label, List<String> labels) {
	}
}
