package cc.fascinated.prism.tenancy.org.dto;

import cc.fascinated.prism.tenancy.org.model.OrgRole;
import jakarta.validation.constraints.NotNull;

public record UpdateMemberRoleRequest(@NotNull OrgRole role) {
}
