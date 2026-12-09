package cc.fascinated.prism.identity.invite.dto;

import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import java.util.UUID;

public record ProjectGrantResponse(UUID projectId, String projectName, ProjectRole role) {
}
