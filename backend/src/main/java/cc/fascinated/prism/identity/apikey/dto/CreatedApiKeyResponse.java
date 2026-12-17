package cc.fascinated.prism.identity.apikey.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import io.swagger.v3.oas.annotations.media.Schema;

public record CreatedApiKeyResponse(
	@Schema(description = "The full key. Shown only once, so copy it now") String key,
	ApiKeyResponse apiKey) {
}
