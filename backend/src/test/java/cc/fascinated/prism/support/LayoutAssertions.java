package cc.fascinated.prism.support;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.dashboard.layout.LayoutSizes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Test helpers: builders for panels and the guarantees every layout operation must keep.
 */
public final class LayoutAssertions {

	public static ObjectNode panel(String id, String type, int x, int y, int w, int h) {
		ObjectNode panel = TestJson.MAPPER.createObjectNode();
		panel.put("id", id);
		panel.put("title", id);
		panel.put("type", type);
		ObjectNode grid = panel.putObject("grid");
		grid.put("x", x);
		grid.put("y", y);
		grid.put("w", w);
		grid.put("h", h);
		return panel;
	}

	public static ObjectNode panelWithoutGrid(String id, String type) {
		ObjectNode panel = panel(id, type, 0, 0, 1, 1);
		panel.remove("grid");
		return panel;
	}

	public static ObjectNode row(String id, int y, boolean collapsed) {
		ObjectNode row = panel(id, "row", 0, y, 24, 1);
		row.put("collapsed", collapsed);
		return row;
	}

	public static ArrayNode panels(ObjectNode... panels) {
		ArrayNode array = TestJson.MAPPER.createArrayNode();
		for (ObjectNode panel : panels) {
			array.add(panel);
		}
		return array;
	}

	public static JsonNode byId(ArrayNode panels, String id) {
		for (JsonNode panel : panels) {
			if (id.equals(panel.path("id").asString())) {
				return panel;
			}
		}
		throw new AssertionError("No panel " + id);
	}

	public static int[] grid(ArrayNode panels, String id) {
		JsonNode grid = byId(panels, id).path("grid");
		return new int[] { grid.path("x").asInt(), grid.path("y").asInt(), grid.path("w").asInt(), grid.path("h").asInt() };
	}

	public static List<String> idsOf(ArrayNode panels) {
		List<String> ids = new ArrayList<>();
		for (JsonNode panel : panels) {
			ids.add(panel.path("id").asString());
		}
		return ids;
	}

	public static List<String> rowIdsTopToBottom(ArrayNode panels) {
		List<JsonNode> rows = new ArrayList<>();
		for (JsonNode panel : panels) {
			if ("row".equals(panel.path("type").asString())) {
				rows.add(panel);
			}
		}
		rows.sort(Comparator.comparingInt((row) -> row.path("grid").path("y").asInt()));
		return new ArrayList<>(rows.stream().map((row) -> row.path("id").asString()).toList());
	}

	public static void assertGuarantees(ArrayNode panels) {
		Set<String> ids = new HashSet<>();
		for (JsonNode panel : panels) {
			assertThat(ids.add(panel.path("id").asString())).as("unique id %s", panel.path("id")).isTrue();
			JsonNode grid = panel.path("grid");
			int x = grid.path("x").asInt();
			int w = grid.path("w").asInt();
			int h = grid.path("h").asInt();
			assertThat(grid.path("y").asInt()).isGreaterThanOrEqualTo(0);
			assertThat(x).isGreaterThanOrEqualTo(0);
			assertThat(x + w).as("%s inside 24 columns", panel.path("id")).isLessThanOrEqualTo(24);
			String type = panel.path("type").asString();
			if ("row".equals(type)) {
				assertThat(new int[] { x, w, h }).containsExactly(0, 24, 1);
			} else {
				LayoutSizes.PanelSizes sizes = LayoutSizes.of(type).orElseThrow();
				assertThat(w).as("%s min width", panel.path("id")).isGreaterThanOrEqualTo(sizes.minSize().w());
				assertThat(h).as("%s min height", panel.path("id")).isGreaterThanOrEqualTo(sizes.minSize().h());
			}
		}
		for (int first = 0; first < panels.size(); first++) {
			for (int second = first + 1; second < panels.size(); second++) {
				assertThat(overlaps(panels.get(first), panels.get(second)))
					.as("%s overlaps %s", panels.get(first).path("id"), panels.get(second).path("id")).isFalse();
			}
		}
		for (JsonNode panel : panels) {
			int y = panel.path("grid").path("y").asInt();
			boolean supported = y == 0;
			for (JsonNode other : panels) {
				supported |= other != panel && columnsOverlap(panel, other)
					&& other.path("grid").path("y").asInt() + other.path("grid").path("h").asInt() == y;
			}
			assertThat(supported).as("%s has a gap above it", panel.path("id")).isTrue();
		}
	}

	private static boolean columnsOverlap(JsonNode first, JsonNode second) {
		int firstX = first.path("grid").path("x").asInt();
		int secondX = second.path("grid").path("x").asInt();
		return firstX < secondX + second.path("grid").path("w").asInt()
			&& secondX < firstX + first.path("grid").path("w").asInt();
	}

	private static boolean overlaps(JsonNode first, JsonNode second) {
		int firstY = first.path("grid").path("y").asInt();
		int secondY = second.path("grid").path("y").asInt();
		return columnsOverlap(first, second) && firstY < secondY + second.path("grid").path("h").asInt()
			&& secondY < firstY + first.path("grid").path("h").asInt();
	}
}
