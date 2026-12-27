package cc.fascinated.prism.analytics.dashboard.migration.step;

import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 5 to 6: adds the {@code pie} panel type and its display options. Older documents are already valid in the
 * new shape, so nothing changes.
 */
@Component
public class PiePanelMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 5;
	}

	@Override
	public void apply(ObjectNode document) {
	}
}
