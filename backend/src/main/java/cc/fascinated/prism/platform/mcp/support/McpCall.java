package cc.fascinated.prism.platform.mcp.support;

import java.util.UUID;

/**
 * The caller and the project of one tool call, after the token's project restriction was checked.
 *
 * @param userId the user the token acts as
 * @param projectId the project the call is about
 */
public record McpCall(UUID userId, UUID projectId) {
}
