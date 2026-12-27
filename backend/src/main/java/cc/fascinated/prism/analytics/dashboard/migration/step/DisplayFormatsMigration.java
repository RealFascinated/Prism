package cc.fascinated.prism.analytics.dashboard.migration.step;

import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 17 to 18: the display format gains rate, CPU, per-operation and other formats. The new ids only add choices,
 * so every version 17 document is already valid and nothing is rewritten.
 */
@Component
public class DisplayFormatsMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 17;
	}

	@Override
	public void apply(ObjectNode document) {
	}
}
