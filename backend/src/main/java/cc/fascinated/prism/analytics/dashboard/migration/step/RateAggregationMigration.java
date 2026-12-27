package cc.fascinated.prism.analytics.dashboard.migration.step;

import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 11 to 12: a query can use the {@code rate} aggregation with a {@code per} unit (also on each metric) and a
 * {@code min_interval}.
 * <p>
 * Every version 11 document is already valid, so nothing changes.
 */
@Component
public class RateAggregationMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 11;
	}

	@Override
	public void apply(ObjectNode document) {
	}
}
