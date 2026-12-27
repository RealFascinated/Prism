package cc.fascinated.prism.analytics.dashboard.migration.step;

import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 4 to 5: a query {@code interval} can be {@code 1s}, {@code 2s}, {@code 5s}, {@code 10s}, {@code 15s} or
 * {@code 30s}.
 * <p>
 * Every version 4 document is already valid: the new intervals only add choices, so nothing changes.
 */
@Component
public class SubMinuteIntervalMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 4;
	}

	@Override
	public void apply(ObjectNode document) {
	}
}
