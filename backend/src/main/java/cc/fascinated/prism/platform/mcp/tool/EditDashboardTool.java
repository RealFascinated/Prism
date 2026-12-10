package cc.fascinated.prism.platform.mcp.tool;

import cc.fascinated.prism.identity.token.model.AccessTokenScope;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.support.McpJson;
import cc.fascinated.prism.platform.mcp.support.RequiresScope;
import cc.fascinated.prism.platform.mcp.write.McpDashboardWriter;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.List;
import java.util.Map;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * Changes a dashboard with an ordered batch of operations.
 */
@Component
public class EditDashboardTool {

	private final McpDashboardWriter writer;

	public EditDashboardTool(McpDashboardWriter writer) {
		this.writer = writer;
	}

	@RequiresScope(AccessTokenScope.DASHBOARDS_WRITE)
	@McpTool(name = "edit_dashboard", description = """
		Changes a dashboard with an ordered list of operations (at most 50), applied one after the other, checked \
		once and saved as one revision: if any operation or the result is invalid, nothing is saved. Operations are \
		objects with an op field: add_panel {panel, after?} (grid is optional; the server sizes and places the panel \
		and packs the grid, after is the id of the panel to put it below), update_panel {id, changes} (changes is a \
		JSON merge patch on the panel: objects merge, null removes a key, arrays are replaced), move_panel {id, grid \
		{x, y, w?, h?}} or {id, after}, remove_panel {id}, add_row {title, after?, id?, collapsed?}, \
		set_row_collapsed {id, collapsed}, set_time {from, to}, set_refresh {refresh}, set_variables {variables} \
		(replaces all), rename {name}. A panel without an id gets one made from its title. Pass expectedVersion from \
		get_dashboard: a stale one fails with version_conflict and the current version. Pass dryRun=true to see \
		exactly what would be saved without saving it. Returns the new version, revision number, outline, warnings \
		(for example a panel that returned no data) and the path of the dashboard in the app. A failure lists every \
		problem with its path and the guide topic to read. Dashboards cannot be deleted here.""")
	public String editDashboard(McpTransportContext context,
		@McpToolParam(description = "Project id from list_projects") String project,
		@McpToolParam(description = "Dashboard id from list_dashboards") String dashboard,
		@McpToolParam(description = "The operations, in the order to apply them") List<Map<String, Object>> operations,
		@McpToolParam(description = "The version you read; the edit fails if the dashboard has moved on",
			required = false) Integer expectedVersion,
		@McpToolParam(description = "true to only preview the save, default false", required = false) Boolean dryRun) {
		return McpJson.write(writer.edit(McpArguments.project(context, project), dashboard, operations,
			expectedVersion, Boolean.TRUE.equals(dryRun)));
	}
}
