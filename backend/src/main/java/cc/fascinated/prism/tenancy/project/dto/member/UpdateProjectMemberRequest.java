package cc.fascinated.prism.tenancy.project.dto.member;

import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import jakarta.validation.constraints.NotNull;

public record UpdateProjectMemberRequest(@NotNull ProjectRole role) {
}
