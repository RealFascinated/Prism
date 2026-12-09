package cc.fascinated.prism.identity.invite.dto;

import cc.fascinated.prism.identity.auth.dto.UserResponse;
import java.util.UUID;

public record AcceptedInviteResponse(UUID orgId, UserResponse user) {
}
