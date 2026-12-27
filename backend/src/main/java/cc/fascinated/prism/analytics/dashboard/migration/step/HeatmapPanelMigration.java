package cc.fascinated.prism.analytics.dashboard.migration.step;

import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 16 to 17: adds the {@code heatmap} panel type, the query's {@code value_buckets} and the display's
 * {@code color_scale}. Older documents are already valid in the new shape, so nothing changes.
 */
@Component
public class HeatmapPanelMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 16;
	}

	@Override
	public void apply(ObjectNode document) {
	}
}
