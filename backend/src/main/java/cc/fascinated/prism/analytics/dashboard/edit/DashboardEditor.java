package cc.fascinated.prism.analytics.dashboard.edit;

import cc.fascinated.prism.analytics.dashboard.layout.DashboardLayout;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.json.JsonMergePatch;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Applies an ordered batch of edit operations to a dashboard in memory. Placement and packing of panels is
 * {@link DashboardLayout}'s job, so the panels stay on a valid grid after every operation; this class only reads the
 * operations and routes them. Nothing here validates the finished definition or stores it: the caller does both once
 * for the whole batch, which is what makes the batch atomic.
 * <p>
 * Operations are objects with an {@code op} naming one of: {@code add_panel} ({@code panel}, optional {@code after}),
 * {@code update_panel} ({@code id}, {@code changes} as an RFC 7396 merge patch), {@code move_panel} ({@code id} and
 * either {@code grid} or {@code after}), {@code remove_panel} ({@code id}), {@code add_row} ({@code title}, optional
 * {@code after}, {@code id}, {@code collapsed}), {@code set_row_collapsed} ({@code id}, {@code collapsed}),
 * {@code set_time} ({@code from}, {@code to}), {@code set_refresh} ({@code refresh}), {@code set_variables}
 * ({@code variables}) and {@code rename} ({@code name}).
 */
public final class DashboardEditor {

	public static final int MAX_OPERATIONS = 50;

	private static final JsonMapper MAPPER = JsonMapper.builder().build();
	private static final String PANELS = "panels";
	private static final String ID = "id";
	private static final String ROW_TYPE = "row";

	/**
	 * The dashboard after a batch.
	 *
	 * @param name the dashboard name
	 * @param definition the definition document
	 * @param touchedPanelIds the ids of the panels the batch added or changed, in the order it first touched them
	 */
	public record Edited(String name, ObjectNode definition, Set<String> touchedPanelIds) {
	}

	/**
	 * Applies the operations in order. The inputs are left untouched.
	 *
	 * @param name the current dashboard name
	 * @param definition the current definition
	 * @param operations the operations, at most {@link #MAX_OPERATIONS}
	 * @return the edited dashboard
	 * @throws DashboardEditException when an operation is malformed or refers to a panel that does not exist; the
	 * batch stops there and nothing it did before is kept
	 */
	public static Edited apply(String name, JsonNode definition, List<JsonNode> operations) {
		if (operations.isEmpty()) {
			throw new DashboardEditException(0, "operations must contain at least one operation");
		}
		if (operations.size() > MAX_OPERATIONS) {
			throw new DashboardEditException(MAX_OPERATIONS, "At most " + MAX_OPERATIONS
				+ " operations fit in one call; split the batch");
		}
		ObjectNode working = ((ObjectNode) definition).deepCopy();
		Edit edit = new Edit(name, working, panelsOf(working));
		for (int index = 0; index < operations.size(); index++) {
			try {
				edit.apply(operations.get(index));
			} catch (ApiException invalid) {
				throw new DashboardEditException(index, describe(operations.get(index)) + invalid.getMessage());
			} catch (DashboardEditException invalid) {
				throw new DashboardEditException(index, describe(operations.get(index)) + invalid.getMessage());
			}
		}
		working.set(PANELS, edit.panels);
		return new Edited(edit.name, working, edit.touched);
	}

	private static String describe(JsonNode operation) {
		String type = operation.path("op").asString("");
		return type.isEmpty() ? "" : type + ": ";
	}

	private static ArrayNode panelsOf(ObjectNode definition) {
		JsonNode panels = definition.path(PANELS);
		return panels instanceof ArrayNode array ? array : MAPPER.createArrayNode();
	}

	private static final class Edit {

		private String name;
		private final ObjectNode definition;
		private ArrayNode panels;
		private final Set<String> touched = new LinkedHashSet<>();

		Edit(String name, ObjectNode definition, ArrayNode panels) {
			this.name = name;
			this.definition = definition;
			this.panels = panels;
		}

		void apply(JsonNode operation) {
			if (!(operation instanceof ObjectNode)) {
				throw problem("Each operation must be an object with an op field");
			}
			String type = operation.path("op").asString("");
			switch (type) {
				case "add_panel" -> addPanel(operation);
				case "update_panel" -> updatePanel(operation);
				case "move_panel" -> movePanel(operation);
				case "remove_panel" -> panels = DashboardLayout.remove(panels, text(operation, ID), false);
				case "add_row" -> addRow(operation);
				case "set_row_collapsed" -> panels = DashboardLayout.setRowCollapsed(panels, text(operation, ID),
					bool(operation, "collapsed"));
				case "set_time" -> {
					ObjectNode time = MAPPER.createObjectNode();
					time.put("from", text(operation, "from"));
					time.put("to", text(operation, "to"));
					definition.set("time", time);
				}
				case "set_refresh" -> definition.put("refresh", text(operation, "refresh"));
				case "set_variables" -> definition.set("variables", array(operation, "variables"));
				case "rename" -> name = text(operation, "name").strip();
				default -> throw problem("Unknown op " + (type.isEmpty() ? "(missing)" : type)
					+ ". Use add_panel, update_panel, move_panel, remove_panel, add_row, set_row_collapsed, "
					+ "set_time, set_refresh, set_variables or rename");
			}
		}

		private void addPanel(JsonNode operation) {
			ObjectNode panel = object(operation, "panel").deepCopy();
			if (ROW_TYPE.equals(panel.path("type").asString())) {
				throw problem("A row is added with add_row");
			}
			if (!panel.has(ID)) {
				panel.put(ID, freshId(panel.path("title").asString(panel.path("type").asString("panel"))));
			}
			panels = DashboardLayout.place(panels, panel, optionalText(operation, "after"));
			touched.add(panel.path(ID).asString());
		}

		private void updatePanel(JsonNode operation) {
			String id = text(operation, ID);
			JsonNode changes = operation.path("changes");
			if (!changes.isObject()) {
				throw problem("changes must be an object, a merge patch where null removes a key");
			}
			if (changes.has(ID) && !id.equals(changes.path(ID).asString())) {
				throw problem("A panel id cannot be changed");
			}
			ArrayNode patched = MAPPER.createArrayNode();
			boolean found = false;
			for (JsonNode panel : panels) {
				if (id.equals(panel.path(ID).asString())) {
					patched.add(JsonMergePatch.apply(panel, changes));
					found = true;
				} else {
					patched.add(panel);
				}
			}
			if (!found) {
				throw problem("There is no panel " + id);
			}
			panels = DashboardLayout.compact(patched);
			touched.add(id);
		}

		private void movePanel(JsonNode operation) {
			String id = text(operation, ID);
			boolean hasGrid = operation.has("grid");
			boolean hasAfter = operation.has("after");
			if (hasGrid == hasAfter) {
				throw problem("Give either grid or after");
			}
			ObjectNode panel = find(id);
			JsonNode current = panel.path("grid");
			if (hasAfter) {
				String afterId = text(operation, "after");
				if (afterId.equals(id)) {
					throw problem("A panel cannot be moved after itself");
				}
				ObjectNode target = find(afterId);
				boolean targetIsRow = ROW_TYPE.equals(target.path("type").asString());
				int x = targetIsRow ? 0 : target.path("grid").path("x").asInt();
				panels = DashboardLayout.move(panels, id, x,
					target.path("grid").path("y").asInt() + target.path("grid").path("h").asInt());
			} else {
				JsonNode grid = operation.path("grid");
				if (!grid.isObject()) {
					throw problem("grid must be an object with x, y and optionally w and h");
				}
				if (grid.has("w") || grid.has("h")) {
					panels = resized(id, grid.path("w").asInt(current.path("w").asInt()),
						grid.path("h").asInt(current.path("h").asInt()));
				}
				panels = DashboardLayout.move(panels, id, grid.path("x").asInt(current.path("x").asInt()),
					grid.path("y").asInt(current.path("y").asInt()));
			}
			touched.add(id);
		}

		private ArrayNode resized(String id, int width, int height) {
			ArrayNode result = MAPPER.createArrayNode();
			for (JsonNode panel : panels) {
				if (id.equals(panel.path(ID).asString())) {
					ObjectNode copy = ((ObjectNode) panel).deepCopy();
					((ObjectNode) copy.path("grid")).put("w", width).put("h", height);
					result.add(copy);
				} else {
					result.add(panel);
				}
			}
			return result;
		}

		private void addRow(JsonNode operation) {
			ObjectNode row = MAPPER.createObjectNode();
			String title = text(operation, "title");
			row.put(ID, operation.has(ID) ? text(operation, ID) : freshId(title));
			row.put("title", title);
			row.put("type", ROW_TYPE);
			if (operation.has("collapsed")) {
				row.put("collapsed", bool(operation, "collapsed"));
			}
			panels = DashboardLayout.addRow(panels, row, optionalText(operation, "after"));
		}

		private ObjectNode find(String id) {
			for (JsonNode panel : panels) {
				if (id.equals(panel.path(ID).asString())) {
					return (ObjectNode) panel;
				}
			}
			throw problem("There is no panel " + id);
		}

		private String freshId(String hint) {
			Set<String> used = new HashSet<>();
			panels.forEach((panel) -> used.add(panel.path(ID).asString()));
			String base = hint.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
			if (base.isEmpty() || Character.isDigit(base.charAt(0))) {
				base = "p_" + base;
			}
			base = base.substring(0, Math.min(base.length(), 40));
			String candidate = base;
			for (int suffix = 2; used.contains(candidate); suffix++) {
				candidate = base + "_" + suffix;
			}
			return candidate;
		}
	}

	private static DashboardEditException problem(String message) {
		return new DashboardEditException(0, message);
	}

	private static String text(JsonNode operation, String field) {
		JsonNode value = operation.path(field);
		if (!value.isString() || value.asString().isBlank()) {
			throw problem(field + " must be a non-empty string");
		}
		return value.asString();
	}

	private static String optionalText(JsonNode operation, String field) {
		return operation.has(field) && !operation.path(field).isNull() ? text(operation, field) : null;
	}

	private static boolean bool(JsonNode operation, String field) {
		if (!operation.path(field).isBoolean()) {
			throw problem(field + " must be true or false");
		}
		return operation.path(field).asBoolean();
	}

	private static ObjectNode object(JsonNode operation, String field) {
		if (!(operation.path(field) instanceof ObjectNode node)) {
			throw problem(field + " must be an object");
		}
		return node;
	}

	private static ArrayNode array(JsonNode operation, String field) {
		if (!(operation.path(field) instanceof ArrayNode node)) {
			throw problem(field + " must be an array");
		}
		return node.deepCopy();
	}
}
