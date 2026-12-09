package cc.fascinated.prism.tenancy.org.dto;

import cc.fascinated.prism.tenancy.org.model.OrgRole;
import java.time.Instant;
import java.util.UUID;

public record OrgMemberResponse(UUID userId, String email, String displayName, OrgRole role, Instant joinedAt) {
}
