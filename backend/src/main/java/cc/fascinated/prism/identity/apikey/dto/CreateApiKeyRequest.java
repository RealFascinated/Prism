package cc.fascinated.prism.identity.apikey.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;

public record CreateApiKeyRequest(
	@NotBlank @Size(max = 100) String name,
	@NotNull ApiKeyKind kind,
	@OptionalProperty @Schema(description = "Required for PUBLIC keys, not allowed for SECRET keys. Example: https://example.com")
	@Size(max = 20) List<@Pattern(regexp = "https?://[a-z0-9.-]+(:[0-9]{1,5})?",
		message = "Use an origin such as https://example.com, without a path") @Size(max = 255) String> allowedOrigins) {
}
