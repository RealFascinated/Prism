package cc.fascinated.prism.analytics.dashboard.layout;

import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import cc.fascinated.prism.common.exception.ApiException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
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
 * its flag; the stored positions stay put and {@link #visiblePanels} derives what the viewer shows.
 */
public final class DashboardLayout {

	private static final int COLUMNS = DashboardDefinitionValidator.GRID_COLUMNS;
	private static final int ROW_HEIGHT = 1;
	private static final String ROW_TYPE = "row";
	private static final String INVALID_CODE = "invalid_dashboard";
	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	private static final Comparator<ObjectNode> READING_ORDER = Comparator.<ObjectNode>comparingInt(
		(panel) -> y(panel)).thenComparing((panel) -> isRow(panel) ? 0 : 1).thenComparingInt((panel) -> x(panel));

	/**
	 * Adds a data panel. Without a {@code grid} the panel gets the default size of its type and goes to the first free
	 * slot of the grid (below the last row, so it joins that section), or, when {@code after} is given, directly below that panel (below the header for a row) with
	 * everything under it moving down. With a {@code grid} the panel keeps that position and size, raised to the
	 * minimum, and anything it lands on is pushed down.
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
		setGrid(panel, x, targetY, w(panel), h(panel));
		return finish(list, id);
	}

	/**
	 * Removes a panel. A row leaves its members behind, which then belong to the row above, unless
	 * {@code withMembers} is set.
	 *
	 * @param panels the current panels
	 * @param id the panel to remove
	 * @param withMembers whether a removed row takes its members with it; ignored for data panels
	 * @return the remaining panels, compacted
	 * @throws ApiException 400 {@code invalid_dashboard} when there is no such panel
	 */
	public static ArrayNode remove(ArrayNode panels, String id, boolean withMembers) {
		List<ObjectNode> list = packed(panels);
		ObjectNode panel = find(list, id);
		Set<String> removed = new HashSet<>(List.of(id));
		if (withMembers && isRow(panel)) {
			members(list, panel).forEach((member) -> removed.add(id(member)));
		}
		list.removeIf((candidate) -> removed.contains(id(candidate)));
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
	 * Brings arbitrary panels into a valid, vertically packed layout: sizes raised to the minimum, panels pulled inside
	 * the columns, overlaps resolved downwards and free space above panels closed. A layout that already satisfies
	 * this is returned unchanged.
	 *
	 * @param panels the panels to pack
	 * @return the packed panels, in the same order
	 * @throws ApiException 400 {@code invalid_dashboard} when a panel has an unknown type
	 */
	public static ArrayNode compact(ArrayNode panels) {
		return finish(packed(panels), null);
	}

	/**
	 * The panels a viewer sees: members of collapsed rows are left out and everything below moves up by the space they
	 * took, so no gap remains. Panels are returned top to bottom, left to right, rows before panels on the same line.
	 *
	 * @param panels the stored panels
	 * @return the visible panels with display positions
	 */
	public static ArrayNode visiblePanels(ArrayNode panels) {
		List<ObjectNode> ordered = packed(panels);
		ordered.sort(READING_ORDER);
		Set<String> hidden = new HashSet<>();
		List<int[]> removals = new ArrayList<>();
		for (int index = 0; index < ordered.size(); index++) {
			ObjectNode row = ordered.get(index);
			if (!isRow(row)) {
				continue;
			}
			int next = index + 1;
			while (next < ordered.size() && !isRow(ordered.get(next))) {
				next++;
			}
			List<ObjectNode> members = ordered.subList(index + 1, next);
			if (!row.path("collapsed").asBoolean(false) || members.isEmpty()) {
				continue;
			}
			members.forEach((member) -> hidden.add(id(member)));
			int sectionEnd = next < ordered.size() ? y(ordered.get(next))
				: members.stream().mapToInt((member) -> y(member) + h(member)).max().orElse(0);
			removals.add(new int[] { sectionEnd, sectionEnd - (y(row) + h(row)) });
		}
		List<ObjectNode> visible = new ArrayList<>();
		for (ObjectNode panel : ordered) {
			if (hidden.contains(id(panel))) {
				continue;
			}
			int shift = removals.stream().filter((removal) -> y(panel) >= removal[0]).mapToInt((removal) -> removal[1]).sum();
			setGrid(panel, x(panel), y(panel) - shift, w(panel), h(panel));
			visible.add(panel);
		}
		return toArray(visible);
	}

	private static List<ObjectNode> packed(ArrayNode panels) {
		List<ObjectNode> list = new ArrayList<>();
		for (JsonNode panel : panels) {
			ObjectNode copy = ((ObjectNode) panel).deepCopy();
			normalize(copy);
			list.add(copy);
		}
		return list;
	}

	private static ArrayNode finish(List<ObjectNode> list, String priorityId) {
		list.forEach(DashboardLayout::normalize);
		verticalCompact(list, priorityId);
		return toArray(list);
	}

	private static ArrayNode toArray(List<ObjectNode> list) {
		ArrayNode array = MAPPER.createArrayNode();
		array.addAll(list);
		return array;
	}

	/**
	 * Forces a panel to a legal size and position: a row is one full-width line, a data panel is at least its minimum
	 * size, at most the grid wide and fully inside the columns. A missing size defaults to the type's default.
	 */
	private static void normalize(ObjectNode panel) {
		JsonNode grid = panel.path("grid");
		int top = Math.max(0, grid.path("y").asInt(0));
		if (isRow(panel)) {
			setGrid(panel, 0, top, COLUMNS, ROW_HEIGHT);
			return;
		}
		LayoutSizes.PanelSizes sizes = LayoutSizes.of(typeOf(panel))
			.orElseThrow(() -> invalid("Panel " + id(panel) + " has the unknown type " + typeOf(panel)));
		int width = Math.clamp(grid.path("w").asInt(sizes.defaultSize().w()), sizes.minSize().w(), COLUMNS);
		int height = Math.max(sizes.minSize().h(), grid.path("h").asInt(sizes.defaultSize().h()));
		int left = Math.clamp(grid.path("x").asInt(0), 0, COLUMNS - width);
		setGrid(panel, left, top, width, height);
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
			if (x(panel) < x(other) + w(other) && x(other) < x(panel) + w(panel) && top < y(other) + h(other)
				&& y(other) < top + h(panel)) {
				return other;
			}
		}
		return null;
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
			if (left < x(other) + w(other) && x(other) < left + width && top < y(other) + h(other)
				&& y(other) < top + height) {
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
		return list.stream().filter((panel) -> id(panel).equals(id)).findFirst()
			.orElseThrow(() -> invalid("There is no panel " + id));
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
		return ROW_TYPE.equals(typeOf(panel));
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
