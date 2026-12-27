package cc.fascinated.prism.tenancy.project.dto.member;

import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record AddProjectMemberRequest(@NotNull UUID userId, @NotNull ProjectRole role) {
}
