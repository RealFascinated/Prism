package cc.fascinated.prism.identity.auth.dto;

import cc.fascinated.prism.common.validation.PasswordRules;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
	@NotBlank @Size(max = 254) String email,
	@NotBlank @Size(max = PasswordRules.MAX_LENGTH) String password) {
}
