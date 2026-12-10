package cc.fascinated.prism.identity.token.dto;

import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record AccessTokenResponse(UUID id, String name, String tokenPrefix,
	List<AccessTokenScope> scopes, List<UUID> projectIds,
	Instant expiresAt, Instant lastUsedAt,
	Instant createdAt) {
}
