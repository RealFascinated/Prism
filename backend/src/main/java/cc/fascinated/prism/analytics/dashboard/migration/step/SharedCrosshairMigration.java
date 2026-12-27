package cc.fascinated.prism.analytics.dashboard.migration.step;

import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 18 to 19: the document-level {@code shared_crosshair} field is removed.
 * <p>
 * Each chart now shows its own tooltip, so the setting has no meaning and the schema no longer allows it.
 */
@Component
public class SharedCrosshairMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 18;
	}

	@Override
	public void apply(ObjectNode document) {
		document.remove("shared_crosshair");
	}
}
