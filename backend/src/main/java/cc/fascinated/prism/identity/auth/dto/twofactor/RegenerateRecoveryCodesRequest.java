package cc.fascinated.prism.identity.auth.dto.twofactor;

import cc.fascinated.prism.common.validation.PasswordRules;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegenerateRecoveryCodesRequest(
	@NotBlank @Size(max = PasswordRules.MAX_LENGTH) String password,
	@NotBlank @Size(max = 16) String code) {
}
