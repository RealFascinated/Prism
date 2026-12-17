package cc.fascinated.prism.analytics.dashboard.layout;

import static cc.fascinated.prism.support.LayoutAssertions.assertGuarantees;
import static cc.fascinated.prism.support.LayoutAssertions.panel;
import static cc.fascinated.prism.support.LayoutAssertions.panelWithoutGrid;
import static cc.fascinated.prism.support.LayoutAssertions.rowIdsTopToBottom;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.LayoutAssertions;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class DashboardLayoutPropertyTests {

	private static final int SEQUENCES = 600;
	private static final int OPERATIONS = 30;
	private static final List<String> TYPES = List.of("timeseries", "bar", "stat", "table", "pie");

	@Test
	void everyOperationKeepsTheGuarantees() {
		Random random = new Random(20260610L);
		for (int sequence = 0; sequence < SEQUENCES; sequence++) {
			ArrayNode panels = LayoutAssertions.MAPPER.createArrayNode();
			int nextId = 0;
			for (int step = 0; step < OPERATIONS; step++) {
				List<String> ids = idsOf(panels);
				List<String> rowsBefore = rowIdsTopToBottom(panels);
				String newId = "p" + nextId++;
				String description = "sequence " + sequence + " step " + step;
				int choice = random.nextInt(9);
				ArrayNode next;
				List<String> expectedRows = new ArrayList<>(rowsBefore);
				boolean rowsMayReorder = false;
				switch (choice) {
					case 0, 1 -> {
						next = DashboardLayout.place(panels, newDataPanel(random, newId), pick(random, ids, true));
					}
					case 2 -> {
						String target = pick(random, ids, false);
						rowsMayReorder = target != null && rowsBefore.contains(target);
						next = target == null ? panels : DashboardLayout.move(panels, target, random.nextInt(30) - 3, random.nextInt(60) - 5);
					}
					case 3 -> {
						String target = pick(random, ids, false);
						next = target == null ? panels : DashboardLayout.remove(panels, target);
						expectedRows.remove(target);
					}
					case 4 -> {
						next = DashboardLayout.addRow(panels, panelWithoutGrid(newId, "row"), pick(random, ids, true));
						rowsMayReorder = true;
					}
					case 5 -> {
						next = rowsBefore.isEmpty() ? panels : DashboardLayout.setRowCollapsed(panels,
							rowsBefore.get(random.nextInt(rowsBefore.size())), random.nextBoolean());
					}
					case 6 -> next = DashboardLayout.compact(scramble(random, panels));
					case 7 -> next = DashboardLayout.place(panels, explicitPanel(random, newId), null);
					default -> next = DashboardLayout.compact(panels);
				}
				panels = next;
				assertGuarantees(panels);
				List<String> rowsAfter = rowIdsTopToBottom(panels);
				if (choice == 4) {
					rowsAfter.remove(newId);
				}
				if (!rowsMayReorder && choice != 6) {
					assertThat(rowsAfter).as(description).isEqualTo(expectedRows);
				}
				assertThat(DashboardLayout.compact(panels)).as(description + " is a fixed point").isEqualTo(panels);
			}
		}
	}

	@Test
	void compactAndCollapseKeepEveryRowsMembers() {
		Random random = new Random(7L);
		for (int sequence = 0; sequence < SEQUENCES; sequence++) {
			ArrayNode panels = LayoutAssertions.MAPPER.createArrayNode();
			for (int step = 0; step < OPERATIONS; step++) {
				String newId = "p" + step;
				panels = random.nextInt(4) == 0 ? DashboardLayout.addRow(panels, panelWithoutGrid(newId, "row"), pick(random, idsOf(panels), true))
					: DashboardLayout.place(panels, newDataPanel(random, newId), pick(random, idsOf(panels), true));
			}
			List<String> membership = membership(panels);
			List<String> rows = rowIdsTopToBottom(panels);
			ArrayNode toggled = rows.isEmpty() ? panels : DashboardLayout.setRowCollapsed(panels, rows.get(0), true);
			assertThat(membership(toggled)).isEqualTo(membership);
			assertThat(membership(DashboardLayout.compact(panels))).isEqualTo(membership);
		}
	}

	private static String pick(Random random, List<String> ids, boolean allowNone) {
		if (ids.isEmpty() || (allowNone && random.nextInt(3) == 0)) {
			return null;
		}
		return ids.get(random.nextInt(ids.size()));
	}

	private static ObjectNode newDataPanel(Random random, String id) {
		return panelWithoutGrid(id, TYPES.get(random.nextInt(TYPES.size())));
	}

	private static ObjectNode explicitPanel(Random random, String id) {
		String type = TYPES.get(random.nextInt(TYPES.size()));
		LayoutSizes.PanelSizes sizes = LayoutSizes.of(type).orElseThrow();
		int width = sizes.minSize().w() + random.nextInt(LayoutSizes.GRID_COLUMNS - sizes.minSize().w() + 1);
		int height = sizes.minSize().h() + random.nextInt(8);
		int left = random.nextInt(LayoutSizes.GRID_COLUMNS - width + 1);
		return panel(id, type, left, random.nextInt(40), width, height);
	}

	/**
	 * Moves every data panel to a random position inside the columns, keeping its size, so compaction has to repair
	 * overlaps and gaps in arbitrary input. Rows keep their full-width grid.
	 */
	private static ArrayNode scramble(Random random, ArrayNode panels) {
		ArrayNode scrambled = LayoutAssertions.MAPPER.createArrayNode();
		for (JsonNode node : panels) {
			ObjectNode copy = ((ObjectNode) node).deepCopy();
			ObjectNode grid = (ObjectNode) copy.get("grid");
			boolean row = "row".equals(copy.path("type").asString());
			grid.put("x", row ? 0 : random.nextInt(LayoutSizes.GRID_COLUMNS - grid.get("w").asInt() + 1));
			grid.put("y", random.nextInt(40));
			scrambled.add(copy);
		}
		return scrambled;
	}

	private static List<String> idsOf(ArrayNode panels) {
		List<String> ids = new ArrayList<>();
		for (JsonNode panel : panels) {
			ids.add(panel.path("id").asString());
		}
		return ids;
	}

	/** Each data panel paired with the row it sits under, in a stable order. */
	private static List<String> membership(ArrayNode panels) {
		List<JsonNode> ordered = new ArrayList<>();
		panels.forEach(ordered::add);
		ordered.sort((first, second) -> {
			int byY = Integer.compare(first.path("grid").path("y").asInt(), second.path("grid").path("y").asInt());
			return byY != 0 ? byY : Integer.compare(first.path("grid").path("x").asInt(), second.path("grid").path("x").asInt());
		});
		List<String> pairs = new ArrayList<>();
		String currentRow = "none";
		for (JsonNode panel : ordered) {
			if ("row".equals(panel.path("type").asString())) {
				currentRow = panel.path("id").asString();
			} else {
				pairs.add(panel.path("id").asString() + "@" + currentRow);
			}
		}
		pairs.sort(String::compareTo);
		return pairs;
	}
}
