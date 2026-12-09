package cc.fascinated.prism.analytics.dashboard.migration;

import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Version 2 to 3: every stat panel gets an explicit {@code display.reduce}, the calculation that turns its series into
 * one number.
 * <p>
 * Stat panels used to guess it from the query: the outer aggregation, or the inner one when a {@code sum} was fed by
 * an inner aggregation. The step applies the same rule once: {@code count} and {@code sum} become {@code sum},
 * {@code latest} becomes {@code last}, {@code min} and {@code max} stay, and every other aggregation becomes
 * {@code avg}. A panel that already has a {@code reduce} keeps it.
 */
@Component
public class StatReduceMigration implements DashboardMigration {

	private static final Map<String, String> REDUCE_OF_AGGREGATION = Map.of(
		"count", "sum",
		"sum", "sum",
		"latest", "last",
		"min", "min",
		"max", "max");

	@Override
	public int fromVersion() {
		return 2;
	}

	@Override
	public void apply(ObjectNode document) {
		for (JsonNode panel : document.path("panels")) {
			if (panel instanceof ObjectNode panelObject && "stat".equals(panel.path("type").asString())) {
				migratePanel(panelObject);
			}
		}
	}

	private static void migratePanel(ObjectNode panel) {
		ObjectNode display = panel.path("display") instanceof ObjectNode existing ? existing : panel.putObject("display");
		if (display.has("reduce")) {
			return;
		}
		JsonNode query = panel.path("query");
		String aggregation = query.path("aggregation").asString();
		JsonNode inner = query.path("inner");
		if ("sum".equals(aggregation) && inner.has("aggregation")) {
			aggregation = inner.path("aggregation").asString();
		}
		display.put("reduce", REDUCE_OF_AGGREGATION.getOrDefault(aggregation, "avg"));
	}
}
