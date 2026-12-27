package cc.fascinated.prism.analytics.dashboard.migration.step;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 21 to 22: {@code order_by} is removed from queries of the {@code actors} source. Saving an actors table used
 * to write a default order into it, which the query layer then rejected, so the panel could not load.
 */
@Component
public class ActorsOrderByMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 21;
	}

	@Override
	public void apply(ObjectNode document) {
		for (JsonNode panel : document.path("panels")) {
			if (panel.path("query") instanceof ObjectNode query && "actors".equals(query.path("source").asString())) {
				query.remove("order_by");
			}
		}
	}
}
