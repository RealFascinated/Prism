package cc.fascinated.prism.platform.audit.dto;

import cc.fascinated.prism.common.config.OptionalProperty;
import java.util.List;

/**
 * @param events the events, newest first
 * @param nextCursor pass as {@code cursor} to get the next page; {@code null} on the last page
 */
public record AuditEventPage(List<AuditEventResponse> events, @OptionalProperty String nextCursor) {
}
