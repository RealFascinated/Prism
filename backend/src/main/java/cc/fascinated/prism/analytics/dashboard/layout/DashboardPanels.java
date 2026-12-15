package cc.fascinated.prism.analytics.dashboard.layout;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The panel {@code type} values of a dashboard definition, and the lookup the layout and the editor share so both
 * report a panel that the document does not have the same way.
 */
public final class DashboardPanels {

	public static final String ROW = "row";
	public static final String TABLE = "table";
	public static final String STAT = "stat";
	public static final String PIE = "pie";
	public static final String HEATMAP = "heatmap";
	public static final String TIME_SERIES = "timeseries";
	public static final String BAR = "bar";

	/** Start of the message for a panel id the document does not have; the id follows it. */
	public static final String MISSING_PANEL = "There is no panel ";

	/**
	 * Finds a panel by its id.
	 *
	 * @param panels the panels to search
	 * @param id the id to look for
	 * @return the first panel with that id, or {@code null} when there is none
	 */
	public static ObjectNode find(Iterable<? extends JsonNode> panels, String id) {
		for (JsonNode panel : panels) {
			if (id.equals(panel.path("id").asString(""))) {
				return (ObjectNode) panel;
			}
		}
		return null;
	}
}
