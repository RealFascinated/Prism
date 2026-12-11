package cc.fascinated.prism.analytics.dashboard.migration;

import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/**
 * Version 14 to 15: time-series panels gain the optional {@code display.smooth}. Absent means straight lines, which is
 * what every older document already draws, so nothing is rewritten.
 */
@Component
public class SmoothLinesMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 14;
	}

	@Override
	public void apply(ObjectNode document) {
	}
}
