package cc.fascinated.prism.analytics.dashboard.migration.step;

import cc.fascinated.prism.analytics.dashboard.canonical.DashboardCanonicaliser;
import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/**
 * Version 7 to 8: stored dashboards are written with every schema default filled in (see
 * {@link DashboardCanonicaliser}), so documents saved before that, such as a row without {@code collapsed} or a panel
 * without {@code display.format}, get the values the viewer always assumed for them.
 */
@Component
public class CanonicalDefaultsMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 7;
	}

	@Override
	public void apply(ObjectNode document) {
		DashboardCanonicaliser.fill(document);
	}
}
