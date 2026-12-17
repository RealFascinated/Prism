package cc.fascinated.prism.identity.token.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import io.swagger.v3.oas.annotations.media.Schema;

public record CreatedAccessTokenResponse(
	@Schema(description = "The full token. Shown only once, so copy it now") String token,
	AccessTokenResponse accessToken) {
}
