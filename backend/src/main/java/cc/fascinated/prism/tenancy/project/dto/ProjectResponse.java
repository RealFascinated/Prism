package cc.fascinated.prism.tenancy.project.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

public record ProjectResponse(UUID id, UUID orgId, String slug, String name, String type, int retentionDays,
	ProjectRole role, Instant createdAt, Instant archivedAt,
	@OptionalProperty @Schema(description = "When the icon was last set; empty when the project has no icon") Instant iconUpdatedAt) {

	public static ProjectResponse of(ProjectView project, ProjectRole role) {
		return new ProjectResponse(project.getId(), project.getOrgId(), project.getSlug(), project.getName(),
			project.getType(), project.getRetentionDays(), role, project.getCreatedAt(), project.getArchivedAt(),
			project.getIconUpdatedAt());
	}
}
