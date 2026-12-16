package cc.fascinated.prism.analytics.pack.dto;

import cc.fascinated.prism.analytics.pack.model.ProjectPack;

public record ProjectTypeResponse(String type, String label) {

	public static ProjectTypeResponse of(ProjectPack pack) {
		return new ProjectTypeResponse(pack.type(), pack.label());
	}
}
