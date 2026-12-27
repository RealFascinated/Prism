package cc.fascinated.prism.identity.auth.dto.twofactor;

import io.swagger.v3.oas.annotations.media.Schema;

public record TwoFactorChallengeResponse(
	@Schema(allowableValues = "true") boolean twoFactorRequired,
	@Schema(description = "Send with the code to /auth/login/2fa within 5 minutes") String challengeToken) {
}
