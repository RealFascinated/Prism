package cc.fascinated.prism.identity.auth.dto.twofactor;

import cc.fascinated.prism.common.config.OptionalProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record TwoFactorLoginRequest(
	@NotBlank @Size(max = 128) String challengeToken,
	@OptionalProperty @Schema(description = "Authenticator code; send this or recoveryCode") @Size(max = 16) String code,
	@OptionalProperty @Schema(description = "Recovery code; send this or code") @Size(max = 32) String recoveryCode) {
}
