package cc.fascinated.prism.identity.invite.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.common.validation.PasswordRules;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AcceptInviteRequest(
	@NotBlank @Size(max = 128) String token,
	@OptionalProperty @Schema(description = "Display name for a new account; defaults to the part of the email before the @")
	@Size(max = 100) String name,
	@OptionalProperty @Schema(description = "Required for a new account; ignored when the address already has an account")
	@Size(min = PasswordRules.MIN_LENGTH, max = PasswordRules.MAX_LENGTH) String password) {
}
