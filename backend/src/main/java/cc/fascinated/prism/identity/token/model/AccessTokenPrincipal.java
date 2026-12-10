package cc.fascinated.prism.identity.token.model;

import java.util.Set;
import java.util.UUID;

/**
 * Who an access token acts as and what it may do.
 *
 * @param tokenId id of the token
 * @param userId the user the token acts as
 * @param name the token's label
 * @param scopes the granted scopes
 * @param projectIds the projects the token is limited to, or {@code null} for every project the user can access
 */
public record AccessTokenPrincipal(UUID tokenId, UUID userId, String name, Set<AccessTokenScope> scopes,
	Set<UUID> projectIds) {
}
