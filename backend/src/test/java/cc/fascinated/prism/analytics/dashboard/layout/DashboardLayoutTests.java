package cc.fascinated.prism.analytics.dashboard.layout;

import static cc.fascinated.prism.support.LayoutAssertions.assertGuarantees;
import static cc.fascinated.prism.support.LayoutAssertions.grid;
import static cc.fascinated.prism.support.LayoutAssertions.panel;
import static cc.fascinated.prism.support.LayoutAssertions.panelWithoutGrid;
import static cc.fascinated.prism.support.LayoutAssertions.panels;
import static cc.fascinated.prism.support.LayoutAssertions.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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

	static Stream<Arguments> rejectedLayoutEdits() {
		ArrayNode start = panels(panel("a", "stat", 0, 0, 6, 4));
		return Stream.of(
			Arguments.of((ThrowingCallable) () -> DashboardLayout.place(start, panelWithoutGrid("a", "stat"), null),
				"already used"),
			Arguments.of((ThrowingCallable) () -> DashboardLayout.place(start, panelWithoutGrid("n", "row"), null), ""),
			Arguments.of((ThrowingCallable) () -> DashboardLayout.place(start, panelWithoutGrid("n", "stat"), "missing"),
				"missing"),
			Arguments.of((ThrowingCallable) () -> DashboardLayout.place(start, panelWithoutGrid("", "stat"), null), ""),
			Arguments.of((ThrowingCallable) () -> DashboardLayout.move(panels(), "x", 0, 0), ""),
			Arguments.of((ThrowingCallable) () -> DashboardLayout.compact(panels(panel("a", "gauge", 0, 0, 6, 4))), ""),
			Arguments.of((ThrowingCallable) () -> DashboardLayout.place(start, panel("n", "stat", 20, 0, 6, 4), null), ""),
			Arguments.of((ThrowingCallable) () -> DashboardLayout.compact(panels(panel("a", "stat", 0, 0, 30, 4))), ""));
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
	void placeDoesNotChangeItsInput() {
		ArrayNode start = panels(panel("a", "timeseries", 0, 3, 12, 8));
		String before = start.toString();
		DashboardLayout.place(start, panelWithoutGrid("n", "stat"), null);
		assertThat(start.toString()).isEqualTo(before);
	}

	@ParameterizedTest
	@MethodSource("rejectedLayoutEdits")
	void layoutEditsRejectBadInput(ThrowingCallable edit, String expectedMessage) {
		assertThatThrownBy(edit).isInstanceOf(ApiException.class).hasMessageContaining(expectedMessage);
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
	void removeARowKeepsItsMembers() {
		ArrayNode start = panels(row("r1", 0, false), panel("a", "stat", 0, 1, 6, 4), row("r2", 5, false),
			panel("b", "stat", 0, 6, 6, 4));
		ArrayNode kept = DashboardLayout.remove(start, "r2");
		assertThat(ids(kept)).containsExactly("r1", "a", "b");
		assertThat(grid(kept, "b")).containsExactly(0, 5, 6, 4);
		assertGuarantees(kept);
	}

	@Test
	void addRowWithoutAfterGoesToTheBottomAndLaterPanelsJoinIt() {
		ArrayNode start = panels(panel("a", "stat", 0, 0, 6, 4));
		ArrayNode withRow = DashboardLayout.addRow(start, panelWithoutGrid("r", "row"), null);
		assertThat(grid(withRow, "r")).containsExactly(0, 4, 24, 1);
		assertThat(grid(withRow, "a")[1]).isEqualTo(0);
		ArrayNode withPanel = DashboardLayout.place(withRow, panelWithoutGrid("b", "stat"), null);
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
	void compactResolvesOverlapsByPushingDownwards() {
		ArrayNode start = panels(panel("a", "timeseries", 0, 0, 12, 8), panel("b", "timeseries", 6, 2, 12, 8),
			panel("c", "stat", 18, 0, 6, 4));
		ArrayNode packed = DashboardLayout.compact(start);
		assertThat(grid(packed, "b")).containsExactly(6, 8, 12, 8);
		assertThat(grid(packed, "c")).containsExactly(18, 0, 6, 4);
		assertGuarantees(packed);
	}
}
