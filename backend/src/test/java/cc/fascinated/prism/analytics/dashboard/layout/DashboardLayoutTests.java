package cc.fascinated.prism.analytics.dashboard.layout;

import static cc.fascinated.prism.analytics.dashboard.layout.LayoutAssertions.assertGuarantees;
import static cc.fascinated.prism.analytics.dashboard.layout.LayoutAssertions.byId;
import static cc.fascinated.prism.analytics.dashboard.layout.LayoutAssertions.grid;
import static cc.fascinated.prism.analytics.dashboard.layout.LayoutAssertions.panel;
import static cc.fascinated.prism.analytics.dashboard.layout.LayoutAssertions.panelWithoutGrid;
import static cc.fascinated.prism.analytics.dashboard.layout.LayoutAssertions.panels;
import static cc.fascinated.prism.analytics.dashboard.layout.LayoutAssertions.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

class DashboardLayoutTests {

	private static List<String> ids(ArrayNode panels) {
		List<String> ids = new ArrayList<>();
		for (JsonNode panel : panels) {
			ids.add(panel.path("id").asString());
		}
		return ids;
	}

	@Test
	void placeUsesTheDefaultSizeAndTheFirstFreeSlot() {
		ArrayNode first = DashboardLayout.place(panels(), panelWithoutGrid("a", "timeseries"), null);
		assertThat(grid(first, "a")).containsExactly(0, 0, 12, 8);
		ArrayNode second = DashboardLayout.place(first, panelWithoutGrid("b", "bar"), null);
		assertThat(grid(second, "b")).containsExactly(12, 0, 12, 8);
		ArrayNode third = DashboardLayout.place(second, panelWithoutGrid("c", "stat"), null);
		assertThat(grid(third, "c")).containsExactly(0, 8, 6, 4);
		ArrayNode fourth = DashboardLayout.place(third, panelWithoutGrid("d", "pie"), null);
		assertThat(grid(fourth, "d")).containsExactly(6, 8, 8, 8);
		assertGuarantees(fourth);
	}

	@Test
	void placeFillsAHoleBesideAShorterPanel() {
		ArrayNode start = panels(panel("tall", "timeseries", 0, 0, 12, 8), panel("short", "stat", 12, 0, 12, 3));
		ArrayNode placed = DashboardLayout.place(start, panelWithoutGrid("n", "stat"), null);
		assertThat(grid(placed, "n")).containsExactly(12, 3, 6, 4);
		assertGuarantees(placed);
	}

	@Test
	void placeAfterAPanelGoesBelowItAndPushesTheRestDown() {
		ArrayNode start = panels(panel("a", "timeseries", 0, 0, 12, 8), panel("b", "timeseries", 0, 8, 12, 8));
		ArrayNode placed = DashboardLayout.place(start, panelWithoutGrid("n", "stat"), "a");
		assertThat(grid(placed, "n")).containsExactly(0, 8, 6, 4);
		assertThat(grid(placed, "b")).containsExactly(0, 12, 12, 8);
		assertThat(ids(placed)).containsExactly("a", "n", "b");
		assertGuarantees(placed);
	}

	@Test
	void placeAfterARowJoinsThatRow() {
		ArrayNode start = panels(row("r1", 0, false), panel("a", "stat", 0, 1, 6, 4), row("r2", 5, false));
		ArrayNode placed = DashboardLayout.place(start, panelWithoutGrid("n", "stat"), "r1");
		assertThat(grid(placed, "n")).containsExactly(0, 1, 6, 4);
		assertThat(grid(placed, "r2")[1]).isGreaterThan(grid(placed, "n")[1]);
		assertGuarantees(placed);
	}

	@Test
	void placeKeepsAGivenGridButRaisesItToTheMinimum() {
		ArrayNode placed = DashboardLayout.place(panels(), panel("n", "timeseries", 20, 0, 2, 1), null);
		assertThat(grid(placed, "n")).containsExactly(18, 0, 6, 4);
	}

	@Test
	void placePushesPanelsOffAnExplicitGrid() {
		ArrayNode start = panels(panel("a", "timeseries", 0, 0, 12, 8));
		ArrayNode placed = DashboardLayout.place(start, panel("n", "timeseries", 0, 0, 12, 8), null);
		assertThat(grid(placed, "n")).containsExactly(0, 0, 12, 8);
		assertThat(grid(placed, "a")).containsExactly(0, 8, 12, 8);
	}

	@Test
	void placeDoesNotChangeItsInput() {
		ArrayNode start = panels(panel("a", "timeseries", 0, 3, 12, 8));
		String before = start.toString();
		DashboardLayout.place(start, panelWithoutGrid("n", "stat"), null);
		assertThat(start.toString()).isEqualTo(before);
	}

	@Test
	void placeRejectsBadInput() {
		ArrayNode start = panels(panel("a", "stat", 0, 0, 6, 4));
		assertThatThrownBy(() -> DashboardLayout.place(start, panelWithoutGrid("a", "stat"), null))
			.isInstanceOf(ApiException.class).hasMessageContaining("already used");
		assertThatThrownBy(() -> DashboardLayout.place(start, panelWithoutGrid("n", "row"), null))
			.isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> DashboardLayout.place(start, panelWithoutGrid("n", "stat"), "missing"))
			.isInstanceOf(ApiException.class).hasMessageContaining("missing");
		assertThatThrownBy(() -> DashboardLayout.place(start, panelWithoutGrid("", "stat"), null))
			.isInstanceOf(ApiException.class);
	}

	@Test
	void moveTakesTheTargetCellAndPushesTheOccupantDown() {
		ArrayNode start = panels(panel("a", "timeseries", 0, 0, 12, 8), panel("b", "timeseries", 12, 0, 12, 8));
		ArrayNode moved = DashboardLayout.move(start, "b", 0, 0);
		assertThat(grid(moved, "b")).containsExactly(0, 0, 12, 8);
		assertThat(grid(moved, "a")).containsExactly(0, 8, 12, 8);
		assertGuarantees(moved);
	}

	@Test
	void moveKeepsThePanelInsideTheColumnsAndPacked() {
		ArrayNode start = panels(panel("a", "stat", 0, 0, 6, 4));
		ArrayNode moved = DashboardLayout.move(start, "a", 22, 30);
		assertThat(grid(moved, "a")).containsExactly(18, 0, 6, 4);
	}

	@Test
	void moveRowCarriesItsMembers() {
		ArrayNode start = panels(row("r1", 0, false), panel("a", "stat", 0, 1, 6, 4), row("r2", 5, false),
			panel("b", "stat", 0, 6, 6, 4));
		ArrayNode moved = DashboardLayout.move(start, "r1", 0, 10);
		assertThat(grid(moved, "r2")[1]).isEqualTo(0);
		assertThat(grid(moved, "b")[1]).isEqualTo(1);
		assertThat(grid(moved, "r1")[1]).isEqualTo(5);
		assertThat(grid(moved, "a")[1]).isEqualTo(6);
		assertGuarantees(moved);
	}

	@Test
	void moveRowInsideItsOwnBlockChangesNothing() {
		ArrayNode start = panels(row("r1", 0, false), panel("a", "stat", 0, 1, 6, 4));
		assertThat(DashboardLayout.move(start, "r1", 0, 3)).isEqualTo(start);
	}

	@Test
	void moveRejectsAnUnknownPanel() {
		assertThatThrownBy(() -> DashboardLayout.move(panels(), "x", 0, 0)).isInstanceOf(ApiException.class);
	}

	@Test
	void removeClosesTheGap() {
		ArrayNode start = panels(panel("a", "timeseries", 0, 0, 12, 8), panel("b", "timeseries", 0, 8, 12, 8));
		ArrayNode removed = DashboardLayout.remove(start, "a", false);
		assertThat(ids(removed)).containsExactly("b");
		assertThat(grid(removed, "b")).containsExactly(0, 0, 12, 8);
	}

	@Test
	void removeARowKeepsItsMembersUnlessAsked() {
		ArrayNode start = panels(row("r1", 0, false), panel("a", "stat", 0, 1, 6, 4), row("r2", 5, false),
			panel("b", "stat", 0, 6, 6, 4));
		ArrayNode kept = DashboardLayout.remove(start, "r2", false);
		assertThat(ids(kept)).containsExactly("r1", "a", "b");
		assertThat(grid(kept, "b")).containsExactly(0, 5, 6, 4);
		ArrayNode dropped = DashboardLayout.remove(start, "r1", true);
		assertThat(ids(dropped)).containsExactly("r2", "b");
		assertThat(grid(dropped, "r2")[1]).isEqualTo(0);
		assertGuarantees(kept);
		assertGuarantees(dropped);
	}

	@Test
	void addRowWithoutAfterGoesToTheBottomAndLaterPanelsJoinIt() {
		ArrayNode start = panels(panel("a", "stat", 0, 0, 6, 4));
		ArrayNode withRow = DashboardLayout.addRow(start, LayoutAssertions.panelWithoutGrid("r", "row"), null);
		assertThat(grid(withRow, "r")).containsExactly(0, 4, 24, 1);
		assertThat(grid(withRow, "a")[1]).isEqualTo(0);
		ArrayNode withPanel = DashboardLayout.place(withRow, LayoutAssertions.panelWithoutGrid("b", "stat"), null);
		assertThat(grid(withPanel, "b")[1]).isGreaterThanOrEqualTo(5);
		assertGuarantees(withPanel);
	}

	@Test
	void addRowAfterAPanelOnlyTakesWhatLiesBelow() {
		ArrayNode start = panels(panel("a", "stat", 0, 0, 6, 4), panel("b", "stat", 0, 4, 6, 4));
		ArrayNode added = DashboardLayout.addRow(start, row("r", 0, false), "a");
		assertThat(grid(added, "a")[1]).isEqualTo(0);
		assertThat(grid(added, "r")[1]).isEqualTo(4);
		assertThat(grid(added, "b")[1]).isEqualTo(5);
		assertGuarantees(added);
	}

	@Test
	void addRowDefaultsCollapsedToFalseAndRejectsDataTypes() {
		ArrayNode added = DashboardLayout.addRow(panels(), panelWithoutGrid("r", "row"), null);
		assertThat(byId(added, "r").path("collapsed").asBoolean(true)).isFalse();
		assertThatThrownBy(() -> DashboardLayout.addRow(panels(), panelWithoutGrid("s", "stat"), null))
			.isInstanceOf(ApiException.class);
	}

	@Test
	void setRowCollapsedOnlyFlipsTheFlag() {
		ArrayNode start = panels(row("r1", 0, false), panel("a", "stat", 0, 1, 6, 4), row("r2", 5, false));
		ArrayNode collapsed = DashboardLayout.setRowCollapsed(start, "r1", true);
		assertThat(byId(collapsed, "r1").path("collapsed").asBoolean()).isTrue();
		assertThat(grid(collapsed, "a")).containsExactly(0, 1, 6, 4);
		assertThat(grid(collapsed, "r2")[1]).isEqualTo(5);
		assertThatThrownBy(() -> DashboardLayout.setRowCollapsed(start, "a", true)).isInstanceOf(ApiException.class);
	}

	@Test
	void visiblePanelsHideCollapsedMembersAndCloseTheGap() {
		ArrayNode start = panels(row("r1", 0, true), panel("a", "stat", 0, 1, 12, 4), row("r2", 5, false),
			panel("b", "stat", 0, 6, 6, 4));
		ArrayNode visible = DashboardLayout.visiblePanels(start);
		assertThat(ids(visible)).containsExactly("r1", "r2", "b");
		assertThat(grid(visible, "r1")[1]).isEqualTo(0);
		assertThat(grid(visible, "r2")[1]).isEqualTo(1);
		assertThat(grid(visible, "b")[1]).isEqualTo(2);
		assertGuarantees(visible);
	}

	@Test
	void visiblePanelsKeepEmptyAndLastCollapsedRowsConsistent() {
		ArrayNode start = panels(row("r1", 0, true), row("r2", 1, true), panel("a", "stat", 0, 2, 6, 4));
		ArrayNode visible = DashboardLayout.visiblePanels(start);
		assertThat(ids(visible)).containsExactly("r1", "r2");
		assertGuarantees(visible);
	}

	@Test
	void compactPacksPanelsUpAndKeepsRowMembers() {
		ArrayNode start = panels(panel("a", "stat", 0, 5, 6, 4), row("r", 12, false), panel("b", "stat", 0, 20, 6, 4));
		ArrayNode packed = DashboardLayout.compact(start);
		assertThat(grid(packed, "a")).containsExactly(0, 0, 6, 4);
		assertThat(grid(packed, "r")[1]).isEqualTo(4);
		assertThat(grid(packed, "b")[1]).isEqualTo(5);
		assertGuarantees(packed);
	}

	@Test
	void compactRepairsOverlapsSizesAndColumns() {
		ArrayNode start = panels(panel("a", "timeseries", 0, 0, 12, 8), panel("b", "timeseries", 6, 2, 30, 1),
			panel("c", "stat", 23, 0, 1, 1));
		ArrayNode packed = DashboardLayout.compact(start);
		assertThat(grid(packed, "b")).containsExactly(0, 8, 24, 4);
		assertThat(grid(packed, "c")).containsExactly(21, 0, 3, 3);
		assertGuarantees(packed);
	}

	@Test
	void compactLeavesAPackedLayoutAlone() {
		ArrayNode start = panels(panel("a", "timeseries", 0, 0, 12, 8), panel("b", "timeseries", 12, 0, 12, 8),
			row("r", 8, false), panel("c", "stat", 0, 9, 6, 4));
		assertThat(DashboardLayout.compact(start)).isEqualTo(start);
	}

	@Test
	void compactRejectsAnUnknownType() {
		assertThatThrownBy(() -> DashboardLayout.compact(panels(panel("a", "gauge", 0, 0, 6, 4))))
			.isInstanceOf(ApiException.class);
	}
}
