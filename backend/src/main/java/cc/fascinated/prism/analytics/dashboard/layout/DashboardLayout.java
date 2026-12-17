package cc.fascinated.prism.analytics.dashboard.layout;

import cc.fascinated.prism.common.exception.ApiException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Places and packs the panels of a dashboard definition on its 24-column grid, the way the dashboard editor does. Every
 * operation takes the {@code panels} array, leaves it untouched and returns a new array in which: ids are unique,
 * every panel fits inside the columns, no panel is smaller than its minimum size (see {@link LayoutSizes}), nothing
 * overlaps and the layout is vertically compacted, so no panel has free space above it. Compaction mirrors the
 * editor's grid: panels are taken top to bottom, left to right and moved up as far as they go, and a panel that lands
 * on another is pushed below it.
 * <p>
 * A row is a full-width, one-unit-high panel. The data panels below it, down to the next row, are its members, so a
 * row can neither be passed by a member nor change order with another row while compacting. Collapsing a row only sets
 * its flag; the stored positions stay put.
 */
public final class DashboardLayout {

	private static final int COLUMNS = LayoutSizes.GRID_COLUMNS;
	private static final int ROW_HEIGHT = 1;
	private static final String INVALID_CODE = "invalid_dashboard";

	private static final Comparator<ObjectNode> READING_ORDER = Comparator.<ObjectNode>comparingInt(
		(panel) -> y(panel)).thenComparing((panel) -> isRow(panel) ? 0 : 1).thenComparingInt((panel) -> x(panel));

	/**
	 * Adds a data panel. Without a {@code grid} the panel gets the default size of its type and goes to the first free
	 * slot of the grid (below the last row, so it joins that section), or, when {@code after} is given, directly below
	 * that panel (below the header for a row) with everything under it moving down. With a {@code grid} the panel keeps
	 * that position and size, and anything it lands on is pushed down; a grid that does not fit is rejected.
	 *
	 * @param panels the current panels
	 * @param newPanel the panel to add, with a unique {@code id} and a data panel {@code type}
	 * @param after the id of the panel to place it below and after in the array, or {@code null}
	 * @return the panels including the new one
	 * @throws ApiException 400 {@code invalid_dashboard} when the id is missing or taken, the type is not a data
	 * panel type or {@code after} is not a panel
	 */
	public static ArrayNode place(ArrayNode panels, ObjectNode newPanel, String after) {
		List<ObjectNode> list = packed(panels);
		ObjectNode panel = newPanel.deepCopy();
		requireNewId(list, panel);
		LayoutSizes.PanelSizes sizes = LayoutSizes.of(typeOf(panel))
			.orElseThrow(() -> invalid("Panel type " + typeOf(panel) + " cannot be placed"));
		ObjectNode target = after == null ? null : find(list, after);
		int insertAt = list.size();
		if (!panel.has("grid")) {
			int width = sizes.defaultSize().w();
			int height = sizes.defaultSize().h();
			if (target == null) {
				int[] slot = firstFreeSlot(list, width, height);
				setGrid(panel, slot[0], slot[1], width, height);
			} else {
				int top = y(target) + h(target);
				int left = isRow(target) ? 0 : Math.min(x(target), COLUMNS - width);
				shiftDown(list, top, height);
				setGrid(panel, left, top, width, height);
				insertAt = list.indexOf(target) + 1;
			}
		} else {
			validate(panel);
		}
		list.add(insertAt, panel);
		return finish(list, id(panel));
	}

	/**
	 * Moves a panel so its top-left corner is at the given cell, pushing whatever is there down. A row moves together
	 * with its members to the given {@code y}, which is read in the layout as it is before the move, and ignores
	 * {@code x}. A data panel's {@code x} is kept inside the grid.
	 *
	 * @param panels the current panels
	 * @param id the panel to move
	 * @param x the target column
	 * @param y the target grid row
	 * @return the panels after the move
	 * @throws ApiException 400 {@code invalid_dashboard} when there is no such panel
	 */
	public static ArrayNode move(ArrayNode panels, String id, int x, int y) {
		List<ObjectNode> list = packed(panels);
		ObjectNode panel = find(list, id);
		int targetY = Math.max(0, y);
		if (isRow(panel)) {
			moveRowBlock(list, panel, targetY);
			return finish(list, null);
		}
		setGrid(panel, Math.clamp(x, 0, COLUMNS - w(panel)), targetY, w(panel), h(panel));
		return finish(list, id);
	}

	/**
	 * Removes a panel. A row leaves its members behind, which then belong to the row above.
	 *
	 * @param panels the current panels
	 * @param id the panel to remove
	 * @return the remaining panels, compacted
	 * @throws ApiException 400 {@code invalid_dashboard} when there is no such panel
	 */
	public static ArrayNode remove(ArrayNode panels, String id) {
		List<ObjectNode> list = packed(panels);
		requirePanel(list, id);
		list.removeIf((candidate) -> id(candidate).equals(id));
		return finish(list, null);
	}

	/**
	 * Adds a row. Without {@code after} it goes at the bottom, like a panel added without {@code after}, so the
	 * panels added next become its members; with {@code after} it goes directly below that panel and only what lies
	 * below becomes its members. A row given without a {@code grid} gets a full-width one, and {@code collapsed} defaults to false.
	 *
	 * @param panels the current panels
	 * @param newRow the row to add, with a unique {@code id} and {@code type} {@code row}
	 * @param after the id of the panel to put the row below, or {@code null}
	 * @return the panels including the new row
	 * @throws ApiException 400 {@code invalid_dashboard} when the id is missing or taken, the type is not
	 * {@code row} or {@code after} is not a panel
	 */
	public static ArrayNode addRow(ArrayNode panels, ObjectNode newRow, String after) {
		List<ObjectNode> list = packed(panels);
		ObjectNode row = newRow.deepCopy();
		requireNewId(list, row);
		if (!isRow(row)) {
			throw invalid("A row needs the type row");
		}
		if (!row.has("collapsed")) {
			row.put("collapsed", false);
		}
		ObjectNode target = after == null ? null : find(list, after);
		int top = target == null ? bottom(list) : y(target) + h(target);
		shiftDown(list, top, ROW_HEIGHT);
		setGrid(row, 0, top, COLUMNS, ROW_HEIGHT);
		list.add(target == null ? list.size() : list.indexOf(target) + 1, row);
		return finish(list, id(row));
	}

	/**
	 * Collapses or expands a row. Only the row's flag changes; its members keep their stored positions.
	 *
	 * @param panels the current panels
	 * @param rowId the row to change
	 * @param collapsed whether the viewer starts with the row folded
	 * @return the panels with the flag set
	 * @throws ApiException 400 {@code invalid_dashboard} when there is no such row
	 */
	public static ArrayNode setRowCollapsed(ArrayNode panels, String rowId, boolean collapsed) {
		List<ObjectNode> list = packed(panels);
		ObjectNode row = find(list, rowId);
		if (!isRow(row)) {
			throw invalid("Panel " + rowId + " is not a row");
		}
		row.put("collapsed", collapsed);
		return finish(list, null);
	}

	/**
	 * Packs a layout that is already valid: overlaps are resolved downwards and free space above panels is closed. A
	 * panel whose grid does not fit is rejected, not moved (see {@code validate}).
	 *
	 * @param panels the panels to pack
	 * @return the packed panels, in the same order
	 * @throws ApiException 400 {@code invalid_dashboard} when a panel's grid does not fit the columns or its minimum size
	 */
	public static ArrayNode compact(ArrayNode panels) {
		return finish(packed(panels), null);
	}

	private static List<ObjectNode> packed(ArrayNode panels) {
		List<ObjectNode> list = new ArrayList<>();
		for (JsonNode panel : panels) {
			ObjectNode copy = ((ObjectNode) panel).deepCopy();
			validate(copy);
			list.add(copy);
		}
		return list;
	}

	private static ArrayNode finish(List<ObjectNode> list, String priorityId) {
		verticalCompact(list, priorityId);
		return toArray(list);
	}

	private static ArrayNode toArray(List<ObjectNode> list) {
		ArrayNode array = JsonNodeFactory.instance.arrayNode();
		array.addAll(list);
		return array;
	}

	/**
	 * Checks a panel's grid against the layout and rejects it when it does not fit, rather than moving it into place: a
	 * row is one full-width line at the left edge, a data panel is at least its minimum size, at most the grid wide and
	 * fully inside the columns. The error names the panel, so the caller can fix the value.
	 *
	 * @param panel the panel to check
	 * @throws ApiException 400 {@code invalid_dashboard} when a grid value is missing, not an integer or outside those bounds
	 */
	private static void validate(ObjectNode panel) {
		if (!hasIntegerGrid(panel)) {
			throw invalid("Panel " + id(panel) + " needs integer grid values x, y, w and h");
		}
		if (y(panel) < 0) {
			throw invalid("Panel " + id(panel) + " starts above the top of the grid");
		}
		if (isRow(panel)) {
			if (x(panel) != 0 || w(panel) != COLUMNS || h(panel) != ROW_HEIGHT) {
				throw invalid("Row " + id(panel) + " must span all " + COLUMNS + " columns and be one unit high");
			}
			return;
		}
		LayoutSizes.PanelSizes sizes = LayoutSizes.of(typeOf(panel))
			.orElseThrow(() -> invalid("Panel " + id(panel) + " has the unknown type " + typeOf(panel)));
		boolean fits = w(panel) >= sizes.minSize().w() && w(panel) <= COLUMNS && h(panel) >= sizes.minSize().h()
			&& x(panel) >= 0 && x(panel) + w(panel) <= COLUMNS;
		if (!fits) {
			throw invalid("Panel " + id(panel) + " must be at least " + sizes.minSize().w() + " by "
				+ sizes.minSize().h() + " and stay within " + COLUMNS + " columns");
		}
	}

	private static boolean hasIntegerGrid(ObjectNode panel) {
		JsonNode grid = panel.path("grid");
		return grid.isObject() && grid.path("x").isIntegralNumber() && grid.path("y").isIntegralNumber()
			&& grid.path("w").isIntegralNumber() && grid.path("h").isIntegralNumber();
	}


	/**
	 * Vertical compaction as the editor's grid does it: items in reading order, each moved up until it touches another
	 * item or the top, then pushed below whatever it still overlaps. On equal positions the priority panel goes first,
	 * so a panel the caller just placed pushes the others and not the other way round.
	 */
	private static void verticalCompact(List<ObjectNode> list, String priorityId) {
		List<ObjectNode> order = new ArrayList<>(list);
		order.sort(Comparator.<ObjectNode>comparingInt((panel) -> y(panel)).thenComparingInt((panel) -> x(panel))
			.thenComparing((panel) -> id(panel).equals(priorityId) ? 0 : 1));
		List<ObjectNode> placed = new ArrayList<>();
		for (ObjectNode panel : order) {
			int bottom = placed.stream().mapToInt((other) -> y(other) + h(other)).max().orElse(0);
			int top = Math.min(bottom, y(panel));
			while (top > 0 && firstCollision(placed, panel, top) == null) {
				top--;
			}
			ObjectNode collision = firstCollision(placed, panel, top);
			while (collision != null) {
				top = y(collision) + h(collision);
				collision = firstCollision(placed, panel, top);
			}
			setGrid(panel, x(panel), top, w(panel), h(panel));
			placed.add(panel);
		}
	}

	private static ObjectNode firstCollision(List<ObjectNode> placed, ObjectNode panel, int top) {
		for (ObjectNode other : placed) {
			if (overlaps(other, x(panel), top, w(panel), h(panel))) {
				return other;
			}
		}
		return null;
	}

	/**
	 * Whether a rectangle of the grid shares a cell with a panel.
	 *
	 * @param panel  the panel to test against
	 * @param left   the left column of the rectangle
	 * @param top    the top grid row of the rectangle
	 * @param width  the width of the rectangle in columns
	 * @param height the height of the rectangle in rows
	 * @return whether the two overlap
	 */
	private static boolean overlaps(ObjectNode panel, int left, int top, int width, int height) {
		return left < x(panel) + w(panel) && x(panel) < left + width && top < y(panel) + h(panel)
			&& y(panel) < top + height;
	}

	private static int bottom(List<ObjectNode> list) {
		return list.stream().mapToInt((panel) -> y(panel) + h(panel)).max().orElse(0);
	}

	private static int lastRowTop(List<ObjectNode> list) {
		return list.stream().filter(DashboardLayout::isRow).mapToInt(DashboardLayout::y).max().orElse(0);
	}

	private static int[] firstFreeSlot(List<ObjectNode> list, int width, int height) {
		for (int top = lastRowTop(list);; top++) {
			for (int left = 0; left + width <= COLUMNS; left++) {
				if (isFree(list, left, top, width, height)) {
					return new int[] { left, top };
				}
			}
		}
	}

	private static boolean isFree(List<ObjectNode> list, int left, int top, int width, int height) {
		for (ObjectNode other : list) {
			if (overlaps(other, left, top, width, height)) {
				return false;
			}
		}
		return true;
	}

	private static void shiftDown(List<ObjectNode> list, int fromY, int amount) {
		for (ObjectNode panel : list) {
			if (y(panel) >= fromY) {
				setGrid(panel, x(panel), y(panel) + amount, w(panel), h(panel));
			}
		}
	}

	/**
	 * The data panels that belong to a row: those after it in reading order, up to the next row.
	 */
	private static List<ObjectNode> members(List<ObjectNode> list, ObjectNode row) {
		List<ObjectNode> ordered = new ArrayList<>(list);
		ordered.sort(READING_ORDER);
		List<ObjectNode> members = new ArrayList<>();
		for (int index = ordered.indexOf(row) + 1; index < ordered.size() && !isRow(ordered.get(index)); index++) {
			members.add(ordered.get(index));
		}
		return members;
	}

	/**
	 * Moves a row and its members as one block so the row lands at {@code targetY}, measured before the move. Dropping
	 * it inside its own block leaves it in place; panels below the landing point make room for the block.
	 */
	private static void moveRowBlock(List<ObjectNode> list, ObjectNode row, int targetY) {
		List<ObjectNode> members = members(list, row);
		Set<String> blockIds = new HashSet<>(List.of(id(row)));
		members.forEach((member) -> blockIds.add(id(member)));
		int blockEnd = Math.max(y(row) + h(row), members.stream().mapToInt((member) -> y(member) + h(member)).max().orElse(0));
		int blockHeight = blockEnd - y(row);
		int insertAt = targetY >= blockEnd ? targetY - blockHeight : Math.min(targetY, y(row));
		int rowY = y(row);
		for (ObjectNode panel : list) {
			int newY;
			if (blockIds.contains(id(panel))) {
				newY = insertAt + (y(panel) - rowY);
			} else {
				int closed = y(panel) >= blockEnd ? y(panel) - blockHeight : y(panel);
				newY = closed >= insertAt ? closed + blockHeight : closed;
			}
			setGrid(panel, x(panel), newY, w(panel), h(panel));
		}
	}

	private static ObjectNode find(List<ObjectNode> list, String id) {
		ObjectNode panel = DashboardPanels.find(list, id);
		if (panel == null) {
			throw invalid(DashboardPanels.MISSING_PANEL + id);
		}
		return panel;
	}

	/**
	 * Fails the same way as {@link #find} when the layout has no panel with that id, for an operation that only needs
	 * to know the panel exists.
	 *
	 * @param list the panels to search
	 * @param id the id the layout must contain
	 * @throws ApiException 400 {@code invalid_dashboard} when no panel has that id
	 */
	private static void requirePanel(List<ObjectNode> list, String id) {
		if (DashboardPanels.find(list, id) == null) {
			throw invalid(DashboardPanels.MISSING_PANEL + id);
		}
	}

	private static void requireNewId(List<ObjectNode> list, ObjectNode panel) {
		if (id(panel).isEmpty()) {
			throw invalid("A panel needs an id");
		}
		if (list.stream().anyMatch((existing) -> id(existing).equals(id(panel)))) {
			throw invalid("The id " + id(panel) + " is already used");
		}
	}

	private static void setGrid(ObjectNode panel, int x, int y, int w, int h) {
		ObjectNode grid = panel.putObject("grid");
		grid.put("x", x);
		grid.put("y", y);
		grid.put("w", w);
		grid.put("h", h);
	}

	private static boolean isRow(ObjectNode panel) {
		return DashboardPanels.ROW.equals(typeOf(panel));
	}

	private static String typeOf(ObjectNode panel) {
		return panel.path("type").asString("");
	}

	private static String id(ObjectNode panel) {
		return panel.path("id").asString("");
	}

	private static int x(ObjectNode panel) {
		return panel.path("grid").path("x").asInt();
	}

	private static int y(ObjectNode panel) {
		return panel.path("grid").path("y").asInt();
	}

	private static int w(ObjectNode panel) {
		return panel.path("grid").path("w").asInt();
	}

	private static int h(ObjectNode panel) {
		return panel.path("grid").path("h").asInt();
	}

	private static ApiException invalid(String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, INVALID_CODE, message);
	}
}
