package cc.fascinated.prism.identity.token.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record CreateAccessTokenRequest(
	@NotBlank @Size(max = 100) String name,
	@NotEmpty List<AccessTokenScope> scopes,
	@OptionalProperty @Schema(description = "Limit the token to these projects. Omit for all your projects.")
	List<UUID> projectIds,
	@OptionalProperty @Schema(description = "30, 90 or 365. Omit for a token that never expires.")
	Integer expiresInDays) {
}
