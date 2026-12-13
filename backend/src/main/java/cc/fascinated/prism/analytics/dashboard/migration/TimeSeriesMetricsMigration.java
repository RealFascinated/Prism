package cc.fascinated.prism.analytics.dashboard.migration;

import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/**
 * Version 15 to 16: a time-series panel can use {@code metrics} (one series per metric) instead of a single
 * {@code aggregation}.
 * <p>
 * Every version 15 document is already valid, so nothing changes.
 */
@Component
public class TimeSeriesMetricsMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 15;
	}

	@Override
	public void apply(ObjectNode document) {
	}
}
