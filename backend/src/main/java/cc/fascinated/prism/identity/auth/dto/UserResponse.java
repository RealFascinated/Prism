package cc.fascinated.prism.identity.auth.dto;

import cc.fascinated.prism.identity.user.UserRole;
import cc.fascinated.prism.identity.user.UserRow;
import java.util.UUID;

public record UserResponse(UUID id, String email, String displayName, UserRole role) {

	public static UserResponse of(UserRow user) {
		return new UserResponse(user.getId(), user.getEmail(), user.getDisplayName(), user.getRole());
	}
}
