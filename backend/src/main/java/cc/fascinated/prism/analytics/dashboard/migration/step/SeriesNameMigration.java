package cc.fascinated.prism.analytics.dashboard.migration.step;

import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 9 to 10: adds the optional {@code display.series_name}. Documents without it are already valid, so the step
 * changes nothing.
 */
@Component
public class SeriesNameMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 9;
	}

	@Override
	public void apply(ObjectNode document) {
	}
}
