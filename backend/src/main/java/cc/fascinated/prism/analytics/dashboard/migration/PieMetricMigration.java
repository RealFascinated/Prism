package cc.fascinated.prism.analytics.dashboard.migration;

import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Version 6 to 7: a pie panel's query becomes a whole-range table query with exactly one {@code group_by} and one
 * entry in {@code metrics}, instead of a bucketed series query with {@code aggregation}.
 * <p>
 * The viewer already drew a pie from the whole range (the aggregation as one metric named {@code value}), so the
 * conversion keeps what was shown: {@code aggregation} and {@code property} become the metric {@code value}, and
 * {@code interval} is dropped. A metric cannot express {@code inner}, so it is dropped as well; when the outer
 * aggregation is a {@code sum} of an inner one, the inner aggregation and property become the metric, the same rule
 * the stat reduce step uses. Version 6 required exactly one {@code group_by}, but a pie without one becomes a stat
 * panel (one slice is one number) and a pie with several keeps the first. A pie that already has {@code metrics}
 * only keeps its first metric.
 */
@Component
public class PieMetricMigration implements DashboardMigration {

	private static final String METRIC_KEY = "value";
	private static final List<String> PIE_ONLY_DISPLAY_OPTIONS = List.of("donut", "legend", "show_values", "max_slices");

	@Override
	public int fromVersion() {
		return 6;
	}

	@Override
	public void apply(ObjectNode document) {
		for (JsonNode panel : document.path("panels")) {
			if (panel instanceof ObjectNode panelObject && "pie".equals(panel.path("type").asString())
				&& panel.path("query") instanceof ObjectNode query) {
				migratePanel(panelObject, query);
			}
		}
	}

	private static void migratePanel(ObjectNode panel, ObjectNode query) {
		toMetric(query);
		if (!(query.path("group_by") instanceof ArrayNode groupBy) || groupBy.isEmpty()) {
			query.remove("group_by");
			panel.put("type", "stat");
			if (panel.path("display") instanceof ObjectNode display) {
				PIE_ONLY_DISPLAY_OPTIONS.forEach(display::remove);
			}
			return;
		}
		while (groupBy.size() > 1) {
			groupBy.remove(groupBy.size() - 1);
		}
	}

	private static void toMetric(ObjectNode query) {
		JsonNode inner = query.path("inner");
		boolean useInner = "sum".equals(query.path("aggregation").asString()) && inner.has("aggregation");
		JsonNode source = useInner ? inner : query;
		if (!source.has("aggregation")) {
			return;
		}
		ObjectNode metric = query.putArray("metrics").addObject();
		metric.put("key", METRIC_KEY);
		metric.set("aggregation", source.path("aggregation"));
		if (source.has("property")) {
			metric.set("property", source.path("property"));
		}
		query.remove(List.of("aggregation", "property", "interval", "inner"));
	}
}
