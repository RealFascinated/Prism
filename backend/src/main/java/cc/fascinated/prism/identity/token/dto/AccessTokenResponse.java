package cc.fascinated.prism.identity.token.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AccessTokenResponse(UUID id, String name, String tokenPrefix,
	List<AccessTokenScope> scopes, @OptionalProperty List<UUID> projectIds,
	@OptionalProperty Instant expiresAt, @OptionalProperty Instant lastUsedAt,
	Instant createdAt) {
}
