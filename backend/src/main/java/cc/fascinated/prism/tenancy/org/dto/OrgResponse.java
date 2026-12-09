package cc.fascinated.prism.tenancy.org.dto;

import cc.fascinated.prism.tenancy.org.model.OrgRole;
import java.time.Instant;
import java.util.UUID;

public record OrgResponse(UUID id, String slug, String name, OrgRole role, Instant createdAt) {
}
