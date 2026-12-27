package cc.fascinated.prism.analytics.dashboard.migration.step;

import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 2 to 3: every stat panel gets an explicit {@code display.reduce}, the calculation that turns its series into
 * one number.
 * <p>
 * Stat panels used to guess it from the query: the outer aggregation, or the inner one when a {@code sum} was fed by
 * an inner aggregation. The step applies the same rule once: {@code count} and {@code sum} become {@code sum},
 * {@code latest} becomes {@code last}, {@code min} and {@code max} stay, and the averaging, unique, percentile and
 * seen-time aggregations become {@code avg}. The table is fixed here rather than read from {@code Aggregation}, so a
 * later change to that enum cannot change what this step does to stored documents. An aggregation not in the table
 * fails the migration rather than being guessed. A panel that already has a {@code reduce} keeps it.
 */
@Component
public class StatReduceMigration implements DashboardMigration {

	private static final Map<String, String> REDUCE_OF_AGGREGATION = Map.ofEntries(
		Map.entry("count", "sum"),
		Map.entry("sum", "sum"),
		Map.entry("latest", "last"),
		Map.entry("min", "min"),
		Map.entry("max", "max"),
		Map.entry("avg", "avg"),
		Map.entry("rate", "avg"),
		Map.entry("unique", "avg"),
		Map.entry("unique_actors", "avg"),
		Map.entry("earliest", "avg"),
		Map.entry("p50", "avg"),
		Map.entry("p90", "avg"),
		Map.entry("p95", "avg"),
		Map.entry("p99", "avg"),
		Map.entry("first_seen", "avg"),
		Map.entry("last_seen", "avg"),
		Map.entry("share_of_cohort", "avg"));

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
		String reduce = REDUCE_OF_AGGREGATION.get(aggregation);
		if (reduce == null) {
			throw new IllegalStateException("Stat panel " + panel.path("id").asString() + " has the aggregation '"
				+ aggregation + "', which cannot be migrated to a reduce");
		}
		display.put("reduce", reduce);
	}
}
