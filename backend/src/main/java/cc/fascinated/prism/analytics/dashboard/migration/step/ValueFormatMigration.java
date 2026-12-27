package cc.fascinated.prism.analytics.dashboard.migration.step;

import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 10 to 11: the value format list grows to Grafana-style units (data sizes and rates per input unit, time
 * units, frequency, throughput, temperature and more currencies). Every existing format id keeps its meaning, so the
 * step changes nothing.
 */
@Component
public class ValueFormatMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 10;
	}

	@Override
	public void apply(ObjectNode document) {
	}
}
