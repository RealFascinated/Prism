package cc.fascinated.prism.tenancy.project.dto.member;

import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import java.time.Instant;
import java.util.UUID;

public record ProjectMemberResponse(UUID userId, String email, String displayName, ProjectRole role, Instant addedAt) {
}
