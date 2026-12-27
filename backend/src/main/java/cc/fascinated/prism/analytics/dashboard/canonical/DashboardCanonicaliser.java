package cc.fascinated.prism.analytics.dashboard.canonical;

import cc.fascinated.prism.analytics.dashboard.layout.DashboardPanels;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.BooleanNode;
import tools.jackson.databind.node.IntNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Writes every default of the definition schema into a dashboard document, so a stored dashboard is the same
 * whichever way it was written (the app, an API client, the MCP server) and readers never have to guess what a missing
 * field means. The values here are the {@code default}s declared in {@code dashboard/definition.schema.json}, except the
 * {@code legend}, whose default depends on the panel type (described in the schema, not declared); a test keeps the
 * two in step. Fields whose absence is meaningful (no {@code decimals}, no {@code show_values}, no
 * {@code limit}) are left out.
 * <p>
 * A table query without {@code order_by} is sorted by its first metric, descending, so that order is written out
 * (except for the {@code usage} and {@code actors} sources, which cannot sort).
 * <p>
 * Used by the validator for every write and by the migration that brought stored documents to this shape, so both
 * produce the same document.
 */
public final class DashboardCanonicaliser {

	/**
	 * Fills the defaults in place; values already present are never changed. Panels or sections of the wrong JSON type
	 * are skipped, so a half-broken document is left for the schema check to report.
	 *
	 * @param document the dashboard definition
	 */
	public static void fill(ObjectNode document) {
		putIfAbsent(document, "refresh", "off");
		for (JsonNode panel : document.path("panels")) {
			if (panel instanceof ObjectNode panelObject) {
				fillPanel(panelObject);
			}
		}
	}

	private static void fillPanel(ObjectNode panel) {
		String type = panel.path("type").asString();
		if (DashboardPanels.ROW.equals(type)) {
			panel.putIfAbsent("collapsed", BooleanNode.FALSE);
			return;
		}
		if (panel.path("query") instanceof ObjectNode query) {
			fillQuery(query, type);
		}
		ObjectNode display = panel.path("display") instanceof ObjectNode existing ? existing : panel.putObject("display");
		putIfAbsent(display, "format", "number");
		switch (type) {
			case DashboardPanels.STAT -> putIfAbsent(display, "reduce", "last");
			case DashboardPanels.TIME_SERIES, DashboardPanels.BAR -> putIfAbsent(display, "legend", "top");
			case DashboardPanels.PIE -> {
				display.putIfAbsent("donut", BooleanNode.TRUE);
				putIfAbsent(display, "legend", "bottom");
				display.putIfAbsent("max_slices", IntNode.valueOf(8));
			}
			case DashboardPanels.HEATMAP -> putIfAbsent(display, "color_scale", "blue");
			default -> {
			}
		}
	}

	private static void fillQuery(ObjectNode query, String type) {
		putIfAbsent(query, "source", "events");
		String source = query.path("source").asString();
		boolean sortable = !"usage".equals(source) && !"actors".equals(source);
		if (query.path("order_by") instanceof ObjectNode order) {
			putIfAbsent(order, "direction", "desc");
		} else if (DashboardPanels.TABLE.equals(type) && sortable && query.path("metrics").path(0).has("key")) {
			ObjectNode order = query.putObject("order_by");
			order.put("by", query.path("metrics").path(0).path("key").asString());
			order.put("direction", "desc");
		}
	}

	private static void putIfAbsent(ObjectNode node, String field, String value) {
		if (!node.has(field)) {
			node.put(field, value);
		}
	}
}
