package cc.fascinated.prism.identity.invite.dto;

import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record ProjectGrantRequest(@NotNull UUID projectId, @NotNull ProjectRole role) {
}
