package cc.fascinated.prism.identity.apikey.dto;

import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ApiKeyResponse(UUID id, String name, ApiKeyKind kind, String keyPrefix, List<String> allowedOrigins,
	Instant createdAt, Instant lastUsedAt, Instant revokedAt) {
}
