package cc.fascinated.prism.analytics.dashboard.migration.step;

import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 12 to 13: a query can use {@code source: metrics} with a {@code metric} name.
 * <p>
 * Every version 12 document is already valid, so nothing changes.
 */
@Component
public class MetricsSourceMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 12;
	}

	@Override
	public void apply(ObjectNode document) {
	}
}
