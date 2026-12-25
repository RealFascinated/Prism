package cc.fascinated.prism.platform.audit.model;

import java.time.Instant;
import java.util.UUID;

public record AuditQuery(String actionPrefix, UUID actorUserId, UUID projectId, Instant from, Instant to,
	String cursor, Integer limit) {
}
