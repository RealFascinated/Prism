package cc.fascinated.prism.identity.auth.dto;

import cc.fascinated.prism.common.validation.PasswordRules;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SetupRequest(
	@NotBlank @Email @Size(max = 254) String email,
	@NotBlank @Size(min = PasswordRules.MIN_LENGTH, max = PasswordRules.MAX_LENGTH) String password,
	@NotBlank @Size(max = 100) String displayName) {
}
