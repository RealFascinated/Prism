package cc.fascinated.prism.platform.audit.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * One entry of the audit log.
 *
 * @param id the event's id
 * @param action the action that was recorded, such as {@code project.created}
 * @param actorUserId the user who did it, {@code null} when nobody was signed in
 * @param actorName the actor's current display name; {@code null} when the account is gone or nobody was signed in
 * @param actorEmail the actor's address when the event happened
 * @param orgId the org it happened in, or {@code null}
 * @param projectId the project it happened in, or {@code null}
 * @param targetType what was acted on, such as {@code api_key}
 * @param targetId the id of the thing acted on
 * @param detail extra facts such as the role or name involved
 * @param ip the client's network address
 * @param userAgent the client's {@code User-Agent} header
 * @param createdAt when it happened
 */
public record AuditEventResponse(UUID id, String action, @OptionalProperty UUID actorUserId, @OptionalProperty String actorName, String actorEmail,
	@OptionalProperty UUID orgId, @OptionalProperty UUID projectId, String targetType, String targetId, JsonNode detail, String ip, String userAgent,
	Instant createdAt) {
}
