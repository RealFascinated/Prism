package cc.fascinated.prism.analytics.dashboard.migration.step;

import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 3 to 4: a query can name its {@code source} ({@code events} or {@code usage}), a stat panel can run a table
 * query with one metric, and the {@code datetime} value format exists.
 * <p>
 * Every version 3 document is already valid: a query without a {@code source} reads events, so nothing changes.
 */
@Component
public class QuerySourceMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 3;
	}

	@Override
	public void apply(ObjectNode document) {
	}
}
