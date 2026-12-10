package cc.fascinated.prism.analytics.dashboard.service;

import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;

/**
 * Adds the origin of a save to dashboard audit entries.
 */
final class DashboardAudit {

	/**
	 * Marks an audit entry with the channel and the caller that made the change.
	 *
	 * @param event the entry
	 * @param origin where the save came from
	 * @return the entry with {@code via} and {@code token} details
	 */
	static AuditEvent withOrigin(AuditEvent event, WriteOrigin origin) {
		return event.detail(AuditDetailKey.VIA, origin.via()).detail(AuditDetailKey.TOKEN, origin.name());
	}
}
