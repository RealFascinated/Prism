package cc.fascinated.prism.platform.audit.dto;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * @param actorName the actor's current display name; {@code null} when the account is gone or nobody was signed in
 * @param actorEmail the actor's address when the event happened
 * @param targetType what was acted on, such as {@code api_key}
 * @param detail extra facts such as the role or name involved
 */
public record AuditEventResponse(UUID id, String action, UUID actorUserId, String actorName, String actorEmail,
	UUID orgId, UUID projectId, String targetType, String targetId, JsonNode detail, String ip, String userAgent,
	Instant createdAt) {
}
