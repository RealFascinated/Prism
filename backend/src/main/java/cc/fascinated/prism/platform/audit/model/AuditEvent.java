package cc.fascinated.prism.platform.audit.model;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * One thing to write to the audit log, built fluently: {@code AuditEvent.of(action).actor(userId).org(orgId)}. The
 * client address, user agent and time come from the current request when it is stored.
 *
 * @param actorUserId the user who did it, or {@code null} when nobody was signed in
 * @param actorEmail the actor's address; {@code null} to use the account's current one
 * @param orgId the org it happened in, or {@code null}
 * @param projectId the project it happened in, or {@code null}
 * @param targetId the id of the thing acted on, or {@code null}
 * @param detail extra non-secret facts, limited to {@link AuditDetailKey}s
 */
public record AuditEvent(AuditAction action, UUID actorUserId, String actorEmail, UUID orgId, UUID projectId,
	AuditTargetType targetType, String targetId, Map<AuditDetailKey, String> detail) {

	public static AuditEvent of(AuditAction action) {
		return new AuditEvent(action, null, null, null, null, null, null, Map.of());
	}

	public AuditEvent actor(UUID userId) {
		return new AuditEvent(action, userId, actorEmail, orgId, projectId, targetType, targetId, detail);
	}

	public AuditEvent actor(UUID userId, String email) {
		return new AuditEvent(action, userId, email, orgId, projectId, targetType, targetId, detail);
	}

	public AuditEvent org(UUID id) {
		return new AuditEvent(action, actorUserId, actorEmail, id, projectId, targetType, targetId, detail);
	}

	public AuditEvent project(UUID id) {
		return new AuditEvent(action, actorUserId, actorEmail, orgId, id, targetType, targetId, detail);
	}

	public AuditEvent target(AuditTargetType type, Object id) {
		return new AuditEvent(action, actorUserId, actorEmail, orgId, projectId, type, String.valueOf(id), detail);
	}

	public AuditEvent detail(AuditDetailKey key, Object value) {
		Map<AuditDetailKey, String> extended = new LinkedHashMap<>(detail);
		extended.put(key, String.valueOf(value));
		return new AuditEvent(action, actorUserId, actorEmail, orgId, projectId, targetType, targetId,
			Map.copyOf(extended));
	}
}
