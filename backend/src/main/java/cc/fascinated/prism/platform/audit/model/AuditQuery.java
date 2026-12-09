package cc.fascinated.prism.platform.audit.model;

import java.time.Instant;
import java.util.UUID;

/**
 * The filters of an audit log listing; every field is optional.
 *
 * @param orgId only events of this org
 * @param actionPrefix only actions starting with this text, such as {@code project.}
 * @param actorUserId only events by this user
 * @param projectId only events of this project
 * @param from only events at or after this time
 * @param to only events before this time
 * @param cursor the {@code nextCursor} of the previous page
 * @param limit page size
 */
public record AuditQuery(UUID orgId, String actionPrefix, UUID actorUserId, UUID projectId, Instant from, Instant to,
	String cursor, Integer limit) {
}
