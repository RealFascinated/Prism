package cc.fascinated.prism.analytics.dashboard.migration.step;

import cc.fascinated.prism.analytics.dashboard.canonical.DashboardCanonicaliser;
import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/**
 * Version 13 to 14: {@code display.legend} also applies to time-series and bar panels and can be {@code top}. Those
 * panels get the {@code top} the legend always had; pie panels keep their stored value.
 */
@Component
public class LegendPositionMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 13;
	}

	@Override
	public void apply(ObjectNode document) {
		DashboardCanonicaliser.fill(document);
	}
}
