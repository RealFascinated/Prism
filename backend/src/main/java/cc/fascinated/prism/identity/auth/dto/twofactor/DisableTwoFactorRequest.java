package cc.fascinated.prism.identity.auth.dto.twofactor;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.common.validation.PasswordRules;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DisableTwoFactorRequest(
	@NotBlank @Size(max = PasswordRules.MAX_LENGTH) String password,
	@OptionalProperty @Schema(description = "Authenticator code; send this or recoveryCode") @Size(max = 16) String code,
	@OptionalProperty @Schema(description = "Recovery code; send this or code") @Size(max = 32) String recoveryCode) {
}
