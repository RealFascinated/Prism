package cc.fascinated.prism.identity.token.model;

import java.util.Set;
import java.util.UUID;

/**
 * Who an access token acts as and what it may do.
 *
 * @param tokenId the id of the token this principal was built from
 * @param userId the user the token acts as
 * @param name the token's label
 * @param scopes the granted scopes
 * @param projectIds the projects the token is limited to, or {@code null} for every project the user can access
 */
public record AccessTokenPrincipal(UUID tokenId, UUID userId, String name, Set<AccessTokenScope> scopes,
	Set<UUID> projectIds) {

	/**
	 * Checks whether the token may act on a project. A token without a project restriction may act on every project
	 * its owner can access.
	 *
	 * @param projectId the project being accessed
	 * @return {@code true} when the token is not limited to projects or the project is in its list
	 */
	public boolean allowsProject(UUID projectId) {
		return projectIds == null || projectIds.contains(projectId);
	}
}
